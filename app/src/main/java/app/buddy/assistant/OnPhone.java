package app.buddy.assistant;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * Models on this phone (issue #63): Buddy downloads llama.cpp's official Android build and a model, and runs the model
 * itself. The engine runs on the phone's NPU (Snapdragon's Hexagon), its GPU or its CPU: Auto takes the fastest that
 * starts. The models show up as the "On this phone" service (a local one: lite mode is on for its chats), and the
 * relay starts the engine with the model a request asks for, then stops it once nothing used it for a while.
 *
 * The engine is a downloaded program: Android lets an app run one only through the system's own loader (linker64),
 * which Buddy does from its Linux folder, where onphone-get puts it. Nothing is in the APK: F-Droid's build has the
 * same code, and the NPU part needs Qualcomm's SDK to build, which F-Droid doesn't have.
 *
 * Qwen4 is the exception: Buddy's own engine runs it, a program in the APK (see BuddyEngine). A build without that
 * program doesn't offer Qwen4. Gemma 4 E2B (Pixel) is another: on a Tensor G5's TPU Google's LiteRT-LM runs it, in a
 * program beside Buddy and outside its Linux (see TpuEngine), and no other phone is offered it.
 *
 * Buddy Code downloads no program (Edition.DOWNLOADED_NATIVE): there Buddy's own engine is the only one, and Qwen4 the
 * only model.
 */
final class OnPhone {
    /** The service's id in Providers. */
    static final String ID = "onphone";
    /** Where the engine listens (127.0.0.1 only, with a key of its own). */
    static final int PORT = Edition.ENGINE_PORT;
    /** The context the engine gives a chat (most models): OpenCode keeps 16k of it free for the answer. */
    static final int CONTEXT = 49152;

    /** The llama.cpp this Buddy was tested with (another one: its log must still say what EngineTurn.listens looks for). */
    static final EngineVersion TESTED = new EngineVersion("b12800", "", "e836a0eca9116079a9293b222bcbc668bc8f5f8806bb878fcde5508d0da78fb8", 71048727L,
            "62ca4badf855f7ce0645f14afb4dd0902844ef40517bdef906b1d2ca96b6d138", 82955117L);

    /** The one in use: that, or another the user picked (not one that is the tested one by now, or was the newest once and is older). */
    static EngineVersion engine(Context c) {
        EngineVersion v = Edition.DOWNLOADED_NATIVE ? EngineVersion.kept(sp(c).getString("llama", "")) : null;
        return v == null || tested(v) || sp(c).getBoolean("llama_newest", false) && TESTED.newer(v) ? TESTED : v;
    }

    static boolean tested(EngineVersion v) {
        return v.tag.equals(TESTED.tag);
    }

    /** The user's pick, or TESTED; newest: picked as that. A chat's next request starts it (an answer under way finishes first). */
    static void setEngine(Context c, EngineVersion v, boolean newest) {
        boolean other = !engine(c).tag.equals(v.tag);
        keepEngine(c, v, newest, null);
        if (other && !ownEngine) stopWhenIdle(); // (the one already in use: a chat's model keeps running)
    }

    /** back: why it is the tested one again, or null. */
    private static void keepEngine(Context c, EngineVersion v, boolean newest, String back) {
        SharedPreferences.Editor e = sp(c).edit().putBoolean("llama_newest", newest && !tested(v)).putString("llama", tested(v) ? "" : v.keep());
        if (back == null) e.remove("llama_back");
        else e.putString("llama_back", back);
        e.apply();
    }

    /** Fetches this version if it isn't here, and only then takes it: until then, and when it fails, the one before runs. */
    static String takeVersion(Context c, EngineVersion v, boolean newest) {
        ENGINE_GET.lock(); // (held till it is taken: ensure0 clears away the versions nobody uses)
        try {
            String err;
            fetchingVersion = true;
            try {
                err = getEngine(c, v, true, null);
            } finally {
                fetchingVersion = false;
            }
            if (err == null) setEngine(c, v, newest);
            return err;
        } finally {
            ENGINE_GET.unlock();
        }
    }

    /** A version the user picked is being fetched: cancel means that. */
    private static volatile boolean fetchingVersion;

    /** The picked one was the newest when it was picked (Buddy doesn't look for newer ones by itself). */
    static boolean newestPicked(Context c) {
        return !tested(engine(c)) && sp(c).getBoolean("llama_newest", false);
    }

    /** Why Buddy went back to the tested one by itself ("" when it didn't), until another is picked. */
    static String wentBack(Context c) {
        return sp(c).getString("llama_back", "");
    }

    /** A model Buddy offers, tested with the engine and Buddy's tools; or one of the user's own (own). */
    static final class Model {
        final String id, name, file, url, sha256, license; // (license: its maker and its licence)
        final long size;
        /** The context it runs with: tested to start on the NPU (a bigger one can't be mapped for it from an app). */
        final int context;
        /** Its strings: what it's good for (R.string). */
        final int note;
        /**
         * Further files of a model split in parts (the engine finds them beside the first): "file sha256" each, or
         * "file sha256 address" for one that comes from elsewhere than the first (Qwen4's expert file).
         */
        String[] parts = {};
        /** Run by Buddy's own engine only (Qwen4), never by llama.cpp's: offered only where the APK has that engine. */
        boolean forBuddyEngine;
        /** Run on the Pixel's TPU only (TpuEngine): offered only on a phone with that chip. */
        boolean forTpu;
        /** Added by the user (OwnModels): from a file (url is "": it can't be downloaded, and its licence isn't known) or by a link. */
        final boolean own;
        /** False for one added by a link until its files are here and their headers were read: nothing runs it before. */
        volatile boolean ready = true;

        /** A model for Buddy's own engine, with its further files ("file sha256 [address]" each, as parts). */
        Model forBuddyEngine(String... parts) {
            this.parts = parts;
            this.forBuddyEngine = true;
            return this;
        }

        Model forTpu() {
            this.forTpu = true;
            return this;
        }

        String partUrl(String file) {
            for (String p : parts) {
                String[] fs = p.split(" ");
                if (fs[0].equals(file) && fs.length > 2) return fs[2];
            }
            return url.substring(0, url.length() - this.file.length()) + file;
        }

        /** The names of all its files, the first one first. */
        List<String> files() {
            List<String> l = new ArrayList<>();
            l.add(file);
            for (String p : parts) l.add(p.split(" ")[0]);
            return l;
        }

        Model(String id, String name, String repo, String rev, String file, long size, String sha256, String license, int note,
              int context) {
            this.id = id;
            this.context = context;
            this.name = name;
            this.file = file;
            // (a repo given as an address is taken as it is: a folder of a repo, as Qwen4's, or a file server on this
            // phone for a model that isn't published yet)
            this.url = repo.startsWith("http") ? repo + "/" + file : "https://huggingface.co/" + repo + "/resolve/" + rev + "/" + file;
            this.size = size;
            this.sha256 = sha256;
            this.license = license;
            this.note = note;
            this.own = false;
        }

        /** One of the user's own, from a file. */
        Model(String id, String name, long size, String sha256, int context) {
            this(id, name, id + ".gguf", "", size, sha256, "", context);
        }

        /** One of the user's own; parts: its further files, as above, each with its address. */
        Model(String id, String name, String file, String url, long size, String sha256, String license, int context, String... parts) {
            this.id = id;
            this.name = name;
            this.file = file;
            this.url = url;
            this.size = size;
            this.sha256 = sha256;
            this.license = license;
            this.context = context;
            this.parts = parts;
            this.note = url.isEmpty() ? R.string.onphone_own_note : R.string.onphone_link_note;
            this.own = true;
        }
    }

    /**
     * Is this model offered in the list? Not Qwen4 in a build without Buddy's own engine (nothing else runs it), and
     * not one fetched from a file server on this phone (nobody else has that server) unless it's downloaded already.
     * The one for the Pixel's TPU only on a phone with that chip, or where its file is. In Buddy Code only Qwen4.
     */
    static boolean offered(android.content.Context c, Model m) {
        if (!Edition.DOWNLOADED_NATIVE && !BuddyEngine.ID.equals(m.id)) return false;
        if (m.forTpu && !TpuEngine.chip()) return downloaded(c, m); // (moved here from another phone: it can be removed)
        // (on its way, or here; one with a link stays in the list until the user removes it)
        if (m.own) return !m.url.isEmpty() || downloaded(c, m) || m.id.equals(OnPhonePanel.busy);
        // (without Buddy's engine Qwen4 isn't offered, unless its files are here: listed, they can be removed)
        if (m.forBuddyEngine && !buddyEngine(c, m)) return downloaded(c, m) || progress(c, m) > 0;
        return !local(m) || downloaded(c, m); // (on phones it wasn't tried on, Qwen4 says so: see untested)
    }

    /**
     * Why this model may not run on this phone, or 0 when it's been tried on such a phone. Only Qwen4 has a say here:
     * Buddy's engine is tuned for the Snapdragon 8 Gen 3's GPU and was tried with 16 GB of memory only. It's offered
     * anyway (so others can try it), with this said beside it and before its download.
     */
    static int untested(Context c, Model m) {
        if (!m.forBuddyEngine) return 0;
        String soc = Build.VERSION.SDK_INT >= 31 ? Build.SOC_MODEL : "";
        if (!qualcomm() || soc == null || !soc.toUpperCase(java.util.Locale.ROOT).startsWith("SM8650"))
            return R.string.onphone_untested_chip;
        long ram = ram(c);
        if (ram > 0 && ram < 14L * 1024 * 1024 * 1024) return R.string.onphone_untested_memory;
        return 0;
    }

    /** Fetched from a server on this phone (127.0.0.1), not from Hugging Face. */
    static boolean local(Model m) {
        return m.url.startsWith("http://127.0.0.1:") || m.url.startsWith("http://localhost:");
    }

    static final Model[] MODELS = {
            // the same Gemma 4 E2B, compiled by Google for the Tensor G5's TPU (only there is it offered)
            new Model(TpuEngine.ID, "Gemma 4 E2B (Pixel)", "litert-community/gemma-4-E2B-it-litert-lm",
                    "c6a1202a829ddd234650c1adaebfa7215c935c8b", "gemma-4-E2B-it_Google_Tensor_G5.litertlm", 3206299658L,
                    "72d056066f34362adcecf6b76995de67ad899f6f33dfe9079593c1acd2984191", "Google · Apache-2.0",
                    R.string.onphone_note_gemma_tpu, TpuEngine.CONTEXT).forTpu(),
            new Model("gemma-4-e2b", "Gemma 4 E2B", "google/gemma-4-E2B-it-qat-q4_0-gguf",
                    "675cff42a74c774d6cb76f76d8eacb49b48c9b93", "gemma-4-E2B_q4_0-it.gguf", 3349516256L,
                    "fa401b55b07ee70a54c6dae3903c783a6e65064312529ea57175cb5f8dec6634", "Google · Apache-2.0",
                    R.string.onphone_note_gemma_e2b, CONTEXT),
            new Model("gemma-4-e2b-buddy", "Gemma 4 E2B Buddy", "ghorbelhamdi/gemma-4-E2B-buddy-GGUF",
                    "6237eb0d49ab9569a09357b4e709ae4ca2ed7aac", "gemma-4-E2B-buddy-Q6_K.gguf", 3829835456L,
                    "fde0fabf9b595f32952dc02e6a2906a192e7c7e4e64e1e5ff0a4dc07ab5e146b", "Google · Apache-2.0",
                    R.string.onphone_note_gemma_e2b_buddy, CONTEXT),
            new Model("gemma-4-e4b", "Gemma 4 E4B", "google/gemma-4-E4B-it-qat-q4_0-gguf",
                    "4b4a2c1d584be7264f87aac328a1bc739ce81b6c", "gemma-4-E4B_q4_0-it.gguf", 5154941280L,
                    "676c35070db6dbe52f93e9c864ee0fba4eddea94b9c875d9cb10daff453fbaee", "Google · Apache-2.0",
                    R.string.onphone_note_gemma_e4b, CONTEXT),
            new Model("qwen3.5-2b", "Qwen3.5 2B", "unsloth/Qwen3.5-2B-GGUF",
                    "f6d5376be1edb4d416d56da11e5397a961aca8ae", "Qwen3.5-2B-Q4_0.gguf", 1214873856L,
                    "cd70221bebaee0503e0f6717e174250cd7825aa88438b3aabec9ad55731d9bb1", "Alibaba · Apache-2.0",
                    R.string.onphone_note_qwen_2b, CONTEXT),
            // Qwen4-35B-A3B (Unsloth's UD-IQ1_S, in two files) run by Buddy's own engine, with the routed experts again
            // as a 2-bit file the GPU reads (made from the Q8_0 weights, published by us); the size is all three.
            new Model(BuddyEngine.ID, "Qwen4 35B-A3B",
                    "https://huggingface.co/unsloth/Qwen4-35B-A3B-GGUF/resolve/3260a77d6f04ad2a5b227b1915b6a1d148140fad/UD-IQ1_S", "",
                    "Qwen4-35B-A3B-UD-IQ1_S-00001-of-00002.gguf", 21272334624L + 10077290496L,
                    "4356054864a5999aabbf931e13198f0c05bc3e9a65f95ab625caa412a2ce25ee", "Alibaba · Apache-2.0", R.string.onphone_note_qwen4, 32768)
                    .forBuddyEngine("Qwen4-35B-A3B-UD-IQ1_S-00002-of-00002.gguf 419b93856e79a6f2338160d98d3b6b75042c57786af92c3010405b7b808dc4b4",
                            BuddyEngine.OVERLAY + " 90806094f7050db6c351288ac29b1a9f30496e02c2668cdfdf073bc90d61950c"
                                    + " https://huggingface.co/ghorbelhamdi/Qwen4-35B-A3B-buddy-experts/resolve/85aaa8eb3a969bfbfec25b9149bee3a9aaa0ca5a/"
                                    + BuddyEngine.OVERLAY),
            // MiniCPM5-15B-A2.5B, the 3-bit file its makers publish for phones, by Buddy's own engine too
            new Model(BuddyEngine.MINICPM, "MiniCPM5 15B", "openbmb/MiniCPM5-15B-A2.5B-Q3_gud-LCO-GGUF",
                    "14ca103cf45a13b7d4bc0be0bf1958e907a40821", "MiniCPM5-15B-A2_5B-Q3_gud-LCO.gguf", 6819610624L,
                    "eaf2ebe86871055a18785b2dc2ab57879db6da36bf6d01bf0a5742aef5870e17", "OpenBMB · Apache-2.0",
                    R.string.onphone_note_minicpm5, 32768).forBuddyEngine(),
            new Model("qwen3.5-4b", "Qwen3.5 4B", "unsloth/Qwen3.5-4B-GGUF",
                    "e87f176479d0855a907a41277aca2f8ee7a09523", "Qwen3.5-4B-Q4_0.gguf", 2583221408L,
                    "298fcb5fe7a77ccc79745ae24751560c5ac56874caff4bb39b1f2055bd72b8bb", "Alibaba · Apache-2.0",
                    R.string.onphone_note_qwen_4b, 32768), // at 49152 its cache didn't map for the NPU
    };

    /** Where it runs: the user's pick ("auto" takes the first that starts, in this order). */
    static final String[] DEVICES = {"auto", "npu", "gpu", "cpu"};

    private OnPhone() {
    }

    static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("onphone", Context.MODE_PRIVATE);
    }

    /** Buddy's list, then the user's own ones, with the one being copied last. */
    static List<Model> all() {
        List<Model> l = new ArrayList<>(java.util.Arrays.asList(MODELS));
        Model coming = OwnModels.coming;
        for (Model m : OwnModels.list()) if (coming == null || !coming.id.equals(m.id)) l.add(m);
        if (coming != null) l.add(coming);
        return l;
    }

    static Model model(String id) {
        for (Model m : all()) if (m.id.equals(id)) return m;
        return null;
    }

    /**
     * What a chat is told whose model (ref) was one of the user's own and is gone; null for any other. byDefault: the agent
     * that uses it for its chats on Default (null: the chat's own pick), as another pick in this chat helps only this one.
     */
    static String gone(Context c, String ref, String byDefault) {
        if (!ID.equals(Providers.idOf(ref)) || !Providers.model(ref).startsWith(Gguf.OWN)) return null;
        String id = Providers.model(ref), name = id.substring(Gguf.OWN.length());
        Model m = model(id);
        // (without Buddy's Linux nothing is known of it: see OwnModels.there)
        if (m != null && downloaded(c, m) || !Linux.installed(c)) return null;
        return byDefault == null ? c.getString(R.string.onphone_own_gone, name)
                : c.getString(R.string.onphone_own_gone_default, name, Account.nameOf(byDefault));
    }

    /** What its card says under its name: what it is good for, or where the user has it from. */
    static String note(Context c, Model m) {
        return m.own && !m.url.isEmpty() ? c.getString(m.note, HfLink.repo(m.url)) : c.getString(m.note);
    }

    /** The models' folder in Buddy's Linux. */
    static final String DIR = "root/.buddy/onphone";

    private static File dir(Context c) {
        try {
            return LinuxPath.file(Linux.root(c), DIR);
        } catch (java.io.IOException e) { // (a link in its place: no models are there)
            return new File(c.getNoBackupFilesDir(), "no-onphone");
        }
    }

    /** The phone's memory as Android reports it (0 if it doesn't say). */
    static long ram(Context c) {
        android.app.ActivityManager am = c.getSystemService(android.app.ActivityManager.class);
        if (am == null) return 0;
        android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        return mi.totalMem;
    }

    /** The context this model gets here, in tokens: what its engine is started with, so its card and the pickers agree. */
    static int window(Context c, Model m) {
        return buddyEngine(c, m) ? BuddyEngine.CONTEXT : m.context;
    }

    /**
     * A Snapdragon phone: the build with the Adreno GPU and Hexagon NPU. Others get the plain build (CPU), and so does
     * a Snapdragon phone whose graphics driver is too old for that build (see oldDriver).
     */
    static boolean snapdragon() {
        return snapdragonChip() && !plainOnly();
    }

    private static boolean snapdragon(Context c, EngineVersion v) {
        return snapdragonChip() && !plainOnly(c, v);
    }

    /**
     * A Snapdragon the Snapdragon build runs on: its CPU part is built for ARMv8.7 with i8mm (Snapdragon 8 Gen 1,
     * 7 Gen 1 and newer). On an older one (888, 865, 778G, 695...) it would stop at the first such instruction, so
     * those get the plain build, whose CPU part picks what the chip has.
     */
    static boolean snapdragonChip() {
        return qualcomm() && i8mm();
    }

    static boolean qualcomm() {
        String soc = Build.VERSION.SDK_INT >= 31 ? Build.SOC_MANUFACTURER : "";
        return "QTI".equalsIgnoreCase(soc) || "Qualcomm".equalsIgnoreCase(soc) || Build.HARDWARE.startsWith("qcom");
    }

    /** The Tensor G5, of the Pixel 10: the only one of Google's chips that what is here for it was measured on. */
    static boolean tensor() {
        return Build.VERSION.SDK_INT >= 31 && "Google".equalsIgnoreCase(Build.SOC_MANUFACTURER) && "Tensor G5".equals(Build.SOC_MODEL);
    }

    /** The cores a llama.cpp model works on (CpuPlan): only on the chips it was measured on, else null. */
    private static CpuPlan cpuPlan() {
        if (!tensor()) return null;
        int n = 0;
        while (new File("/sys/devices/system/cpu/cpu" + n).isDirectory()) n++;
        long[] capacity = new long[n];
        for (int i = 0; i < n; i++) {
            try {
                byte[] b = java.nio.file.Files.readAllBytes(new File("/sys/devices/system/cpu/cpu" + i + "/cpu_capacity").toPath());
                capacity[i] = Long.parseLong(new String(b, java.nio.charset.StandardCharsets.US_ASCII).trim());
            } catch (java.io.IOException | NumberFormatException | SecurityException e) {
                return null;
            }
        }
        return CpuPlan.of(capacity);
    }

    private static Boolean i8mm;

    /** Every core of the CPU has the i8mm instructions (the kernel's "Features" lines). */
    static synchronized boolean i8mm() {
        if (i8mm == null) {
            int lines = 0, with = 0;
            try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader("/proc/cpuinfo"))) {
                for (String l; (l = r.readLine()) != null; ) {
                    if (!l.startsWith("Features")) continue;
                    lines++;
                    if ((" " + l.substring(l.indexOf(':') + 1) + " ").contains(" i8mm ")) with++;
                }
            } catch (java.io.IOException ignored) {
            }
            i8mm = lines > 0 && with == lines;
        }
        return i8mm;
    }

    /** The OpenCL stand-in's version (native/clshim.c): raise it with every change there. */
    private static final int SHIM = 2;

    /**
     * The Snapdragon build couldn't even load here: the plain one is used, for as long as nothing changed that could
     * make it load (the engine, the OpenCL stand-in, the phone's system and so its graphics driver).
     */
    static boolean plainOnly() {
        Context c = BuddyApp.context();
        return c != null && plainOnly(c, engine(c));
    }

    private static boolean plainOnly(Context c, EngineVersion v) {
        return plainMark(v).equals(sp(c).getString(plainKey(v), ""));
    }

    private static String plainMark(EngineVersion v) {
        // (the tested one doesn't need what version 2 added: a phone that runs its plain build needn't fetch both again)
        return v.tag + "/" + (tested(v) ? 1 : SHIM) + "/" + android.os.Build.VERSION.INCREMENTAL;
    }

    private static String plainKey(EngineVersion v) {
        return tested(v) ? "engine_plain_only_for" : "engine_other_plain_only_for";
    }

    /**
     * The Snapdragon build won't load on this phone: its GPU part needs OpenCL 3.0 calls the phone's driver doesn't
     * have (issue #108, Android 13: "cannot locate symbol clCreateBufferWithProperties referenced by
     * libggml-opencl.so"), and the program loads that part for every chip, the CPU too.
     */
    static boolean oldDriver(String err) {
        return err != null && err.contains("CANNOT LINK EXECUTABLE") && err.contains("libggml-opencl");
    }

    static long engineSize() {
        return engine(BuddyApp.context()).size(snapdragon());
    }

    static long engineSize(Context c, EngineVersion v) {
        return v.size(snapdragon(c, v));
    }

    static boolean engineReady(Context c) {
        if (!Edition.DOWNLOADED_NATIVE) return false;
        return engineReady(c, engine(c));
    }

    private static boolean engineReady(Context c, EngineVersion v) {
        File dir = engineDir(c, v);
        if (!new File(dir, "bin/llama-server").isFile()) return false;
        if (!tested(v)) return kind(c, v).equals(note(dir));
        return v.tag.equals(sp(c).getString("engine", "")) && snapdragon(c, v) == sp(c).getBoolean("engine_snapdragon", false);
    }

    /** In the folder of a version the user picked: which it is, and of which of its two builds. (The tested one's is noted in sp.) */
    private static final String KIND = "kind";

    private static String note(File dir) {
        try {
            return new String(java.nio.file.Files.readAllBytes(new File(dir, KIND).toPath()), java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            return "";
        }
    }

    private static String kind(Context c, EngineVersion v) {
        return v.tag + (snapdragon(c, v) ? " snapdragon" : " plain");
    }

    static boolean downloaded(Context c, Model m) {
        if (!Edition.DOWNLOADED_NATIVE && !m.forBuddyEngine) return false; // (its files may be here, but nothing runs it)
        if (!m.ready) return false;
        if (!new File(dir(c), "models/" + m.file).isFile()) return false;
        for (String p : m.parts) if (!new File(dir(c), "models/" + p.split(" ")[0]).isFile()) return false;
        return true;
    }

    static List<Model> downloaded(Context c) {
        List<Model> out = new ArrayList<>();
        for (Model m : all()) if (downloaded(c, m)) out.add(m);
        return out;
    }

    /** Bytes of it on the phone so far (a download in progress: its .part file). */
    static long progress(Context c, Model m) {
        if (m == OwnModels.coming) return OwnModels.copied;
        long n = 0;
        for (String f : m.files()) {
            File part = new File(dir(c), "models/" + f + ".part"), done = new File(dir(c), "models/" + f);
            n += part.isFile() ? part.length() : done.isFile() ? done.length() : 0;
        }
        return n;
    }

    /** The engine this model needs, in bytes: all of it, and what has come so far. */
    static long engineSize(Model m) {
        return m.forTpu ? TpuEngine.size() : engineSize();
    }

    static long engineProgress(Context c, Model m) {
        return engineProgress(c) + (m.forTpu ? TpuEngine.fetched : 0);
    }

    static long engineProgress(Context c) {
        File f = new File(dir(c), "tmp/engine.tgz");
        return f.isFile() ? f.length() : 0;
    }

    static String device(Context c) {
        // (without the module for the NPU there is no such choice: a pick from elsewhere runs as Auto, and reads as it)
        if (!Edition.DOWNLOADED_NATIVE && "npu".equals(sp(c).getString("device", ""))) return "auto";
        return sp(c).getString("device", "auto");
    }

    static void setDevice(Context c, String d) {
        if (d.equals(device(c))) return; // (the one already picked: a chat's model keeps running)
        sp(c).edit().putString("device", d).apply();
        stopWhenIdle(); // the next request starts it there (an answer under way finishes first)
        final Context app = c.getApplicationContext(); // (Qwen4's window depends on which engine the pick gives it)
        new Thread(() -> sync(app), "onphone-sync").start();
    }

    /**
     * Thinking before each answer: off unless the user turns it on. llama.cpp's own default ("auto") turns it on for
     * any model whose template can think, though Qwen3.5 2B is made to answer without: thinking, a small model took
     * 20-30 s a step and went in circles on a chat's title; without, 1-2 s and the same tool calls (Gemma 4 E2B chose
     * a little worse without it: one of three steps took the long way).
     */
    static boolean think(Context c) {
        return sp(c).getBoolean("think", false);
    }

    static void setThink(Context c, boolean on) {
        if (on == think(c)) return;
        sp(c).edit().putBoolean("think", on).apply();
        stopWhenIdle(); // the next request starts it that way
    }

    /** The memory for the experts of the models on Buddy's engine, in MiB, as the user picked it; 0: Auto. */
    static int expertMemory(Context c) {
        int mib = sp(c).getInt("expert_memory", 0);
        for (int e : BuddyEngine.EXPERTS) if (e == mib) return mib;
        return 0;
    }

    static void setExpertMemory(Context c, int mib) {
        if (mib == expertMemory(c)) return;
        sp(c).edit().putInt("expert_memory", mib).apply();
        if (BuddyEngine.runs(running)) stopWhenIdle(); // the next request starts it that way
    }

    /** Device or combination selected at the last successful start, or "" before its first start. */
    static String ranOn(Context c) {
        return sp(c).getString("ran_on", "");
    }

    // ------------------------------------------------------------------ downloads

    /** Runs onphone-get in Buddy's Linux; null when it went through, else what went wrong. (Parakeet's too.) */
    static String get(Context c, String... args) {
        return get(c, null, args);
    }

    /**
     * As get, for a file of a model Buddy offers, which is on Hugging Face: with a download server in mainland China
     * from ModelScope first, when that has the same file; asked again as long as it gets further (a connection that
     * dropped), since the other can't be reached there. What one of them left half done, the other goes on with.
     */
    static String getModel(Context c, java.util.function.BooleanSupplier stopped, String kind, String url, String sha, String file) {
        String there = Mirrors.modelScope(c) ? ModelScope.address(sha) : null;
        if (there == null) return get(c, kind, url, sha, file);
        File part = new File(dir(c), ("model".equals(kind) ? "models/" : "stt/model/") + file + ".part");
        String err;
        long had;
        do {
            had = part.length();
            err = get(c, kind, there, sha, file);
            if (err == null || stopped.getAsBoolean()) return err;
        } while (part.length() > had);
        String other = get(c, kind, url, sha, file);
        return other == null ? null : "ModelScope: " + err + "\nHugging Face: " + other;
    }

    /** started: told of the download's process, or null. */
    private static String get(Context c, java.util.function.Consumer<Process> started, String... args) {
        try {
            Helper.sync(c); // (the script comes with the app's Linux files)
            String[] cmd = new String[args.length + 2];
            cmd[0] = "/bin/bash";
            cmd[1] = "/root/bin/onphone-get";
            System.arraycopy(args, 0, cmd, 2, args.length);
            Process p = Linux.builder(c, cmd).redirectErrorStream(true).start();
            p.getOutputStream().close();
            if (started != null) started.accept(p);
            StringBuilder out = new StringBuilder();
            try (InputStream in = p.getInputStream()) {
                byte[] b = new byte[4096];
                int n;
                while ((n = in.read(b)) > 0) if (out.length() < 4000) out.append(new String(b, 0, n, "UTF-8"));
            }
            int code = p.waitFor();
            String said = out.toString().trim();
            return code == 0 && said.endsWith("OK") ? null : said.isEmpty() ? "exit " + code : said;
        } catch (Exception e) {
            return String.valueOf(e.getMessage());
        }
    }

    /**
     * Downloads and the engine each have a lock of their own: the screen never waits behind either. DOWNLOADS: one
     * download from a screen at a time, Parakeet's included (its screen and this one each wait for the other's to end),
     * or the copy of a file the user adds (OwnModels).
     * ENGINE_GET: one fetch of the engine at a time, taken only while it's fetched, so a chat that needs the engine
     * (ensure) waits for that and nothing else, not for a model's or Parakeet's download. Order: DOWNLOADS or
     * ENGINE_LOCK, then ENGINE_GET; nothing else is taken while ENGINE_GET is held.
     */
    static final Object DOWNLOADS = new Object();
    private static final Object ENGINE_LOCK = new Object();
    private static final java.util.concurrent.locks.ReentrantLock ENGINE_GET = new java.util.concurrent.locks.ReentrantLock();

    /**
     * Fetches the engine if it's missing or another version; null when it's there. In Buddy Code it only says why not, as
     * the answer to an old chat's model too (ensure0).
     */
    static String getEngine(Context c) {
        if (!Edition.DOWNLOADED_NATIVE) return "This model isn't in Buddy Code. On the phone itself it runs only Qwen4.";
        return getEngine(c, false, null);
    }

    static String getEngine(Context c, boolean screen, java.util.function.Consumer<Process> started) {
        return getEngine(c, engine(c), screen, started);
    }

    /** screen: for a download from a screen, which the user may have cancelled while it waited here. */
    private static String getEngine(Context c, EngineVersion v, boolean screen, java.util.function.Consumer<Process> started) {
        ENGINE_GET.lock();
        try {
            if (screen && cancelled) return CANCELLED;
            if (engineReady(c, v)) return null;
            boolean sd = snapdragon(c, v);
            // (the version the user had picked is the tested one of a Buddy that was updated since: no need to fetch it again)
            File picked = new File(engineDir(c).getParentFile(), "engine-" + v.tag);
            if (tested(v) && kind(c, v).equals(note(picked))) {
                Linux.deleteTree(engineDir(c, v));
                if (picked.renameTo(engineDir(c, v))) {
                    sp(c).edit().putString("engine", v.tag).putBoolean("engine_snapdragon", sd).apply();
                    return null;
                }
            }
            String err = get(c, started, "engine", v.url(sd), v.sha(sd));
            if (err == null) err = takeEngine(c, engineDir(c, v), v.sha(sd), tested(v) ? null : kind(c, v));
            if (err == null && tested(v)) sp(c).edit().putString("engine", v.tag).putBoolean("engine_snapdragon", sd).apply();
            return screen && cancelled && err != null ? CANCELLED : err;
        } finally {
            ENGINE_GET.unlock();
        }
    }

    private static final java.util.concurrent.atomic.AtomicBoolean engineTried = new java.util.concurrent.atomic.AtomicBoolean();

    /**
     * A model is here but its engine isn't (Buddy's update came with another one): fetched ahead of the next chat, which
     * may be offline. Tried once while Buddy runs, without a word, on a network that isn't metered and only as long
     * as it stays so; a chat that needs the engine meanwhile waits for it, and one that fails is fetched by that chat.
     */
    static void maybeGetEngine(Context c) {
        if (!Edition.DOWNLOADED_NATIVE || engineTried.get()) return;
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            boolean needed = false;
            for (Model m : downloaded(app)) needed |= !m.forBuddyEngine && !m.forTpu;
            if (!needed || engineReady(app) || !Linux.installed(app) || !Browser.unmetered(app)
                    || dir(app).getUsableSpace() < 300L * 1024 * 1024) return;
            if (!ENGINE_GET.tryLock()) return; // (it's being fetched for a screen or a chat)
            final android.net.ConnectivityManager cm = app.getSystemService(android.net.ConnectivityManager.class);
            final android.net.ConnectivityManager.NetworkCallback[] net = {null};
            try {
                if (!engineTried.compareAndSet(false, true)) return;
                String err = getEngine(app, false, p -> {
                    android.net.ConnectivityManager.NetworkCallback watch = new android.net.ConnectivityManager.NetworkCallback() {
                        @Override
                        public void onCapabilitiesChanged(android.net.Network n, android.net.NetworkCapabilities is) {
                            if (!is.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED) && p.isAlive()) Linux.stop(p);
                        }
                    };
                    try {
                        cm.registerDefaultNetworkCallback(watch);
                        net[0] = watch;
                    } catch (RuntimeException e) { // (the network can't be watched: not now, then)
                        Linux.stop(p);
                    }
                });
                if (err != null) android.util.Log.w("BuddyOnPhone", "engine: " + err);
            } finally {
                ENGINE_GET.unlock();
                if (net[0] != null) cm.unregisterNetworkCallback(net[0]);
            }
        }, "onphone-engine").start();
    }

    /** Where llama.cpp's engine is and runs from: outside Buddy's Linux, whose files every agent with Linux tools can change. */
    static File engineDir(Context c) {
        return engineDir(c, engine(c));
    }

    /** One the user picked has a folder of its own beside the tested one's, so going back needs no download. */
    private static File engineDir(Context c, EngineVersion v) {
        return new File(c.getNoBackupFilesDir(), "onphone/engine" + (tested(v) ? "" : "-" + v.tag));
    }

    /** All that is there of llama.cpp. */
    static File[] engineDirs(Context c) {
        File[] all = new File(c.getNoBackupFilesDir(), "onphone").listFiles(f -> f.getName().equals("engine") || f.getName().startsWith("engine-"));
        return all == null ? new File[0] : all;
    }

    /** Versions nobody uses any more go (nothing runs from them: called when no engine does). */
    private static void clearEngines(Context c, EngineVersion v) {
        if (!ENGINE_GET.tryLock()) return; // (one is being fetched, or about to be taken)
        try {
            for (File f : engineDirs(c)) if (f.getName().startsWith("engine-") && !f.equals(engineDir(c, v)) && !f.getName().equals("engine-" + TESTED.tag)) Linux.deleteTree(f);
        } finally {
            ENGINE_GET.unlock();
        }
    }

    /** Takes the downloaded archive out of Linux, checked as it is copied, and unpacks the engine from that copy. */
    private static String takeEngine(Context c, File to, String sha, String kind) {
        File from = new File(dir(c), "tmp/engine.tgz");
        File tmp = new File(to.getParentFile(), "engine.tmp"), tgz = new File(tmp, "tgz"), x = new File(tmp, "x"), fresh = new File(tmp, "new");
        Linux.deleteTree(tmp);
        x.mkdirs();
        try {
            boolean right = EngineFiles.copy(from, tgz, sha);
            //noinspection ResultOfMethodCallIgnored
            from.delete();
            if (!right) return "The download didn't match its checksum. Try again.";
            try (InputStream in = new java.util.zip.GZIPInputStream(new java.io.BufferedInputStream(new java.io.FileInputStream(tgz), 65536))) {
                Linux.untar(in, x);
            }
            EngineFiles.pick(x, fresh);
            if (kind != null) java.nio.file.Files.write(new File(fresh, KIND).toPath(), kind.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            Linux.deleteTree(to);
            if (!fresh.renameTo(to)) return "Couldn't put the engine in place.";
            Linux.deleteTree(new File(dir(c), "engine")); // (until 3.0 it was there)
            return null;
        } catch (Exception e) {
            return String.valueOf(e.getMessage());
        } finally {
            Linux.deleteTree(tmp);
        }
    }

    /** This model runs on Buddy's own engine here: it's one of its own, and the APK has the engine. */
    static boolean buddyEngine(Context c, Model m) {
        return BuddyEngine.available(m.id, new File(c.getApplicationInfo().nativeLibraryDir));
    }

    private static boolean buddyDsp(File nativeDir) {
        return Build.VERSION.SDK_INT >= 31 && BuddyEngine.hasDsp(nativeDir, Build.SOC_MODEL);
    }

    /** The engine this model runs on is there: Buddy's own (in the APK) for Qwen4, the TPU's for its one, llama.cpp's for the others. */
    static boolean backendReady(Context c, Model m) {
        return m.forBuddyEngine ? buddyEngine(c, m) : m.forTpu ? TpuEngine.ready(c) : engineReady(c);
    }

    /** Fetches the TPU's libraries if they're missing: null when they're there. screen: as in getEngine. */
    private static String getTpu(Context c, boolean screen) {
        if (!TpuEngine.chip()) return NO_TPU;
        ENGINE_GET.lock(); // (it is fetched to the same place as llama.cpp)
        try {
            if (screen && cancelled) return CANCELLED;
            if (TpuEngine.ready(c)) return null;
            String err = TpuEngine.fetch(c, new File(dir(c), "tmp/engine.tgz"), (url, sha) ->
                    screen && cancelled ? CANCELLED : get(c, "engine", url, sha)); // (Cancel finds no download to end between two of them)
            return screen && cancelled && err != null ? CANCELLED : err;
        } finally {
            ENGINE_GET.unlock();
        }
    }

    private static final String NO_TPU = "This model runs only on the AI chip of a Pixel with a Tensor G5.";

    /** What download() returns when the user cancelled it (not a failure to show, and not done either). */
    static final String CANCELLED = "cancelled";
    /** Qwen4 asked for in a build without Buddy's own engine (it isn't offered there: a chat may still name it). */
    /** The phone's free memory as Android reports it (what other apps can still get), in bytes; 0 if it doesn't say. */
    static long freeMemory(Context c) {
        android.app.ActivityManager am = c.getSystemService(android.app.ActivityManager.class);
        if (am == null) return 0;
        android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        return mi.availMem;
    }

    /**
     * Closes the apps resting in the background, for memory the model and the apps in use can have (a screen recorder
     * beside a Qwen4 run, say). Android lets an app close only its own processes, so the helper does it as the shell
     * user (see Hidden.closeResting): only background processes, not the app on screen, nor Buddy or another app with
     * a notification of its own. {before, after} free bytes; null with the reason when the helper isn't there. Not on
     * the main thread.
     */
    static long[] freeBackground(Context c, String[] why) {
        long before = freeMemory(c);
        try {
            if (!Hidden.setUp(c)) {
                why[0] = c.getString(R.string.onphone_free_needs_helper);
                return null;
            }
            Hidden.closeResting(c);
        } catch (Hidden.Unavailable e) {
            why[0] = String.valueOf(e.getMessage());
            return null;
        }
        try {
            Thread.sleep(1500); // (the memory of closed apps is given back over a moment)
        } catch (InterruptedException ignored) {
        }
        return new long[]{before, freeMemory(c)};
    }

    private static final String NO_BUDDY_ENGINE = "This model runs only on Buddy's own engine, which this build of Buddy doesn't have.";

    /**
     * Fetches the engine (if needed) and the model, then lists it as one of the service's; null when done,
     * CANCELLED when the user stopped it (nothing is listed then), else what went wrong.
     */
    static String download(Context c, Model m) {
        if (!Edition.DOWNLOADED_NATIVE && !m.forBuddyEngine) return getEngine(c); // (why not)
        String err;
        synchronized (DOWNLOADS) {
            err = cancelled ? CANCELLED : backendReady(c, m) ? null : m.forBuddyEngine ? NO_BUDDY_ENGINE
                    : m.forTpu ? getTpu(c, true) : getEngine(c, true, null);
            List<String[]> files = new ArrayList<>(); // {address, SHA-256, name}
            files.add(new String[]{m.url, m.sha256, m.file});
            for (String p : m.parts) {
                String[] fs = p.split(" ");
                files.add(new String[]{m.partUrl(fs[0]), fs[1], fs[0]});
            }
            // (one that only Hugging Face has comes first: where that can't be reached, it fails before the GBs, not after)
            if (Mirrors.modelScope(c)) files.sort(java.util.Comparator.comparing(f -> ModelScope.address(f[1]) != null));
            for (String[] f : files)
                if (err == null && !cancelled && !new File(dir(c), "models/" + f[2]).isFile()) err = getFile(c, m, f[0], f[1], f[2]);
            if (m.own && !cancelled) err = OwnModels.look(c, m, err);
            if (err == null && cancelled && !downloaded(c, m)) err = CANCELLED;
        }
        if (err == null) sync(c);
        return err;
    }

    private static String getFile(Context c, Model m, String url, String sha, String file) {
        if (!m.own) return getModel(c, () -> cancelled, "model", url, sha, file);
        // (someone else's file: over https alone, and no more bytes than the model is said to have, its other files counted)
        long left = m.size;
        for (String f : m.files()) if (!f.equals(file)) left -= new File(dir(c), "models/" + f).length();
        return get(c, p -> OwnModels.watch(c, m, p), "model", url, sha, file, String.valueOf(Math.max(0, left)));
    }

    /** Set when the user cancels a download: its end isn't shown as a failure. */
    static volatile boolean cancelled;

    /**
     * Stops the screen's download (in the background: it waits on Buddy's Linux). The model's only, unless the
     * engine is what it's fetching now: a chat may be fetching the engine too (ensure), and keeps it. Each curl is
     * found by where it writes, so Parakeet's download (onphone/stt/) goes on.
     */
    static void cancel(Context c) {
        cancelled = true;
        if (OwnModels.coming != null) { // (a copy: nothing is fetched for it yet)
            OwnModels.cancel();
            return;
        }
        final Context app = c.getApplicationContext();
        final Model now = model(String.valueOf(OnPhonePanel.busy));
        final boolean engine = fetchingVersion || !(now == null ? engineReady(c) : backendReady(c, now));
        new Thread(() -> {
            try { // curl first, then the script; the [x] keeps each pattern from matching this command's own shell
                Linux.exec(app, (engine ? "pkill -f '[c]url -sSfL --retry 3 .*/onphone/tmp/engine[.]tgz' ;"
                        + " pkill -f '[o]nphone-get engine ' ; " : "")
                        + "pkill -f '[c]url -sSfL --retry 3 .*/onphone/models/.*[.]part' ; pkill -f '[o]nphone-get model '", 10);
            } catch (Exception ignored) {
            }
        }, "onphone-cancel").start();
    }

    static void delete(Context c, Model m) {
        if (m.id.equals(running) || m.name.equals(loading)) stopWhenIdle(); // (it would keep the file's room until then)
        //noinspection ResultOfMethodCallIgnored
        new File(dir(c), "models/" + m.file).delete();
        //noinspection ResultOfMethodCallIgnored
        new File(dir(c), "models/" + m.file + ".part").delete();
        for (String p : m.parts) {
            //noinspection ResultOfMethodCallIgnored
            new File(dir(c), "models/" + p.split(" ")[0]).delete();
            //noinspection ResultOfMethodCallIgnored
            new File(dir(c), "models/" + p.split(" ")[0] + ".part").delete();
        }
        if (m.own) {
            for (String f : m.files()) for (String end : new String[]{".part.sha", ".part.err"})
                //noinspection ResultOfMethodCallIgnored
                new File(dir(c), "models/" + f + end).delete(); // (onphone-get's: nothing of it stays)
            OwnModels.remove(c, m.id);
            sp(c).edit().remove(startedOn(m)).apply();
        }
        sp(c).edit().remove(speedKey(m.id)).apply();
        if (m.forTpu) TpuEngine.delete(c);
        if (m.forBuddyEngine) { // (the chats' starts it kept: hundreds of MB, and of no use without it)
            Linux.deleteTree(new File(dir(c), BuddyEngine.cache(m.id)));
            //noinspection ResultOfMethodCallIgnored
            new File(dir(c), BuddyEngine.prompts(m.id)).delete();
        }
        sync(c);
    }

    /**
     * The "On this phone" service, as the models on the phone are: there while there's one, with a key only Buddy
     * knows (another app on the phone can reach 127.0.0.1 too). Its models don't come from asking the server, which
     * runs only while a chat uses it (see Providers.refresh).
     */
    static synchronized void sync(Context c) {
        try {
            List<Model> have = downloaded(c);
            Providers.P p = Providers.find(ID);
            if (have.isEmpty()) {
                if (p != null) Providers.remove(c, ID);
                return;
            }
            JSONArray models = new JSONArray();
            for (Model m : have) {
                models.put(new JSONObject().put("id", m.id).put("name", m.name).put("window", window(c, m))
                        .put("efforts", new JSONArray()));
            }
            synchronized (Providers.class) { // (as Providers itself changes them: the relay reads them meanwhile)
                if (p == null) p = new Providers.P(ID);
                p.name = c.getString(R.string.onphone_service);
                p.openai = "http://127.0.0.1:" + PORT + "/v1";
                p.anthropic = "";
                p.models = models;
            }
            String key = Secrets.get(c, Providers.secretName(ID));
            if (key == null || key.isEmpty()) {
                byte[] b = new byte[24];
                new java.security.SecureRandom().nextBytes(b);
                key = android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP | android.util.Base64.URL_SAFE);
            }
            Providers.save(c, p, key);
        } catch (Exception e) {
            android.util.Log.w("Buddy", "onphone sync", e);
        }
    }

    // ------------------------------------------------------------------ heat

    /** The engine running is the Buddy Engine: it writes the status file, and pauses itself when the phone is hot. */
    private static volatile boolean ownEngine;
    /** The running engine's log (each kind writes its own): what workLine and movedAt read. */
    private static volatile File engineLog;

    /**
     * Too hot for any engine. Before that, from "severe", it only pauses and carries on once the phone has cooled
     * (stopping it lost the request and the loaded model): the Buddy Engine by itself, llama.cpp's by brake().
     */
    private static boolean mustStop(Context c) {
        return heat(c, android.os.PowerManager.THERMAL_STATUS_CRITICAL);
    }

    /** Too hot to start one: an agent whose answer the heat ended asks again at once, and would load the model anew. */
    private static boolean mustWait(Context c) {
        return heat(c, android.os.PowerManager.THERMAL_STATUS_SEVERE);
    }

    private static boolean heat(Context c, int from) {
        android.os.PowerManager pm = c.getSystemService(android.os.PowerManager.class);
        return pm != null && pm.getCurrentThermalStatus() >= from;
    }

    /** llama.cpp's server is halted until the phone cools down, in the middle of a request. */
    private static volatile boolean held;
    private static final Object HELD_LOCK = new Object();
    /** How long it was halted so far, all pauses together; when this pause began; heldMs as the engine's request came. */
    private static long heldMs, heldSince, heldBefore;

    private static void hold(boolean on) {
        synchronized (HELD_LOCK) {
            if (on == held) return;
            long now = android.os.SystemClock.elapsedRealtime();
            if (on) heldSince = now;
            else heldMs += now - heldSince;
            held = on;
        }
        WatchLink.changed();
    }

    /** elapsedRealtime without the pauses: a speed counts the time the server worked. */
    private static long worked() {
        synchronized (HELD_LOCK) {
            return (held ? heldSince : android.os.SystemClock.elapsedRealtime()) - heldMs;
        }
    }

    /** The connections of the requests with the engine, and the run each belongs to. */
    private static final java.util.Map<HttpURLConnection, String> OPEN = new java.util.concurrent.ConcurrentHashMap<>();
    private static final ThreadLocal<HttpURLConnection> MY_OPEN = new ThreadLocal<>();

    /** This thread's request goes to the engine over this connection (in place of an earlier one, when it is sent again). */
    static void connection(HttpURLConnection con) {
        String run = McpServer.CALLER_RUN.get();
        if (run == null) return;
        HttpURLConnection was = MY_OPEN.get();
        if (was != null) OPEN.remove(was);
        MY_OPEN.set(con);
        OPEN.put(con, run);
    }

    /** Hangs up for runs that are over: a halted server says nothing, so nobody would notice that the agent is gone. */
    private static void hangUp() {
        for (java.util.Map.Entry<HttpURLConnection, String> e : OPEN.entrySet())
            if (McpServer.over(e.getValue())) e.getKey().disconnect();
    }

    /** An engine being ended: brake() leaves it alone. */
    private static volatile Process ending;

    /** Slows llama.cpp's server down on a hot phone and pauses it on a too hot one, by halting its process (HeatBrake). */
    private static void brake(Context c, Process p) {
        final int pid = pidOf(p);
        final android.os.PowerManager pm = c.getSystemService(android.os.PowerManager.class);
        if (pid <= 0 || pm == null) return;
        new Thread(() -> {
            HeatBrake b = new HeatBrake();
            boolean halted = false;
            while (p.isAlive() && p != ending) {
                hangUp();
                long now = android.os.SystemClock.uptimeMillis();
                int rest = HeatBrake.NONE;
                if (inFlight.get() == 0) b.idle();
                else rest = b.rest(pm.getCurrentThermalStatus(), pm.getThermalHeadroom(10), now);
                hold(rest == HeatBrake.ALL);
                if (b.over(now)) {
                    heatStop(p);
                    break;
                }
                if (rest > 0 && !halted) halted = signal(p, pid, SIGSTOP);
                else if (rest == 0 && halted) halted = !signal(p, pid, SIGCONT);
                android.os.SystemClock.sleep(rest > 0 ? rest : 1000);
                if (rest > 0 && rest < HeatBrake.ALL) {
                    if (halted) halted = !signal(p, pid, SIGCONT);
                    android.os.SystemClock.sleep(HeatBrake.ALL - rest);
                }
            }
            hold(false);
        }, "onphone-heat").start();
    }

    /**
     * Ends this engine for heat, at once: another chat may hold ENGINE_LOCK while it waits for this very engine's answer,
     * and by the time it lets go another engine may run.
     */
    private static void heatStop(Process p) {
        heatStopped = ending = p;
        new Thread(() -> {
            end(p);
            synchronized (ENGINE_LOCK) {
                if (proc == p) stop();
            }
        }, "onphone-stop").start();
    }

    private static final int SIGCONT = 18, SIGSTOP = 19;

    private static boolean signal(Process p, int pid, int signal) {
        if (!p.isAlive() || signal == SIGSTOP && p == ending) return false; // (its number may be another's by now)
        android.os.Process.sendSignal(pid, signal);
        return true;
    }

    private static boolean watching;
    /** The engine the heat ended: an answer it was in the middle of says so (brokeOff). */
    private static volatile Process heatStopped;

    /** While the engine runs: stopped as soon as the phone gets too hot (a chat then says why on its next step). */
    private static synchronized void watchHeat(Context c) {
        if (watching) return;
        android.os.PowerManager pm = c.getSystemService(android.os.PowerManager.class);
        if (pm == null) return;
        watching = true;
        pm.addThermalStatusListener(c.getMainExecutor(), status -> {
            Process p = proc;
            if (p != null && p.isAlive() && mustStop(c)) heatStop(p);
        });
    }

    // ------------------------------------------------------------------ the engine

    private static volatile Process proc;

    /** The engine runs. For readers outside ENGINE_LOCK (the screens' polls): proc read once, stop() empties it meanwhile. */
    private static boolean alive() {
        Process p = proc;
        return p != null && p.isAlive();
    }
    private static volatile String running = "";
    private static volatile long lastUsed;
    /** Requests going through the relay now: the engine isn't idle while one is answered. */
    private static final java.util.concurrent.atomic.AtomicInteger inFlight = new java.util.concurrent.atomic.AtomicInteger();
    /** Those of them that aren't a preload's (WarmUp): answers somebody waits for. */
    private static final java.util.concurrent.atomic.AtomicInteger answers = new java.util.concurrent.atomic.AtomicInteger();
    private static final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    /** Stopped this long after its last request: it holds GBs of memory. */
    private static final long IDLE_MS = 10 * 60_000;
    private static final Runnable idleStop = () -> new Thread(() -> {
        synchronized (ENGINE_LOCK) { // (checked again here: a request may have begun meanwhile)
            if (inFlight.get() == 0 && android.os.SystemClock.elapsedRealtime() - lastUsed >= IDLE_MS) stop();
        }
    }, "onphone-idle").start();

    /** The idle stop counts from now. */
    static void touch() {
        lastUsed = android.os.SystemClock.elapsedRealtime();
        main.removeCallbacks(idleStop);
        main.postDelayed(idleStop, IDLE_MS + 1000);
    }

    /** This thread's request is with the engine: true for an answer, false for a preload's (null: none is). */
    private static final ThreadLocal<Boolean> BEGUN = new ThreadLocal<>();

    /** A request the engine answers starts (see ensure); endIfBegun() when its answer is through (see Relay). */
    private static void begin(boolean preload) {
        if (inFlight.getAndIncrement() == 0) synchronized (HELD_LOCK) {
            heldBefore = heldMs;
        }
        if (!preload) answers.incrementAndGet();
        BEGUN.set(!preload);
        String chat = McpServer.CALLER_CHAT.get();
        MINE.set(chat);
        if (chat != null && HOT.remove(chat)) WatchLink.changed();
        ANSWERS.set(proc); // (inside ENGINE_LOCK: the engine ensure just found or started)
        if (chat != null) synchronized (SERVING) {
            SERVING.add(chat);
        }
        touch();
        if (!preload) Voice.screenHold();
    }

    static void endIfBegun() {
        Boolean answer = BEGUN.get();
        if (answer == null) return;
        BEGUN.remove();
        keepSpeed();
        String chat = MINE.get();
        MINE.remove();
        ANSWERS.remove();
        HttpURLConnection con = MY_OPEN.get();
        MY_OPEN.remove();
        if (con != null) OPEN.remove(con);
        if (chat != null) synchronized (SERVING) {
            SERVING.remove(chat);
        }
        if (answer) answers.decrementAndGet();
        inFlight.decrementAndGet();
        touch();
    }

    private static String speedKey(String model) {
        return "speed." + model;
    }

    /** This model's speeds in its last request that was long enough to tell (0: not known). */
    static LastSpeed lastSpeed(Context c, String model) {
        return LastSpeed.kept(sp(c).getString(speedKey(model), ""));
    }

    /** A request is through: how fast it was, from the log of the engine that answered it. */
    private static void keepSpeed() {
        Context c = BuddyApp.context();
        File log = engineLog;
        String model = running;
        if (c == null || log == null || model.isEmpty() || ANSWERS.get() != proc) return; // (another one runs by now)
        String before = sp(c).getString(speedKey(model), ""), now = LastSpeed.kept(before).after(tailText(log, 65536)).keep();
        if (!now.equals(before)) sp(c).edit().putString(speedKey(model), now).apply();
    }

    /** The model that loads or works on a request now, or "". */
    static String atWork() {
        String name = loading;
        if (name != null) {
            for (Model m : all()) if (m.name.equals(name)) return m.id;
            return "";
        }
        return inFlight.get() > 0 && alive() ? running : "";
    }

    /** The chat whose request the engine has now, as far as it is one of Buddy's; else null. */
    static String servedChat() {
        synchronized (SERVING) {
            return SERVING.isEmpty() || Lite.WARM_ID.equals(SERVING.get(0)) ? null : SERVING.get(0);
        }
    }

    /** The chats whose requests are with the engine, the one it answers first (it takes one at a time; the others wait). */
    private static final java.util.List<String> SERVING = new ArrayList<>();
    private static final ThreadLocal<String> MINE = new ThreadLocal<>();
    /** Chats whose last request the heat ended or refused: their agent tries again for minutes, and their line says why. */
    private static final java.util.Set<String> HOT = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** The engine that answers this thread's request. */
    private static final ThreadLocal<Process> ANSWERS = new ThreadLocal<>();

    /**
     * The engine's answer to this thread's request broke off: why, for the chat, and in engine-errors.log (its own log
     * starts anew with the next model, and an engine Android closes writes nothing). The agent alone only knew that a
     * connection was closed (issue #209). An engine that still runs: what broke the connection. Null when nobody waits.
     */
    static String brokeOff(Context c, java.io.IOException broke) {
        Process p = ANSWERS.get();
        if (p == null) return null;
        boolean ended;
        try { // (its connection goes a moment before its process is seen to have ended)
            ended = p.waitFor(6, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            return null;
        }
        if (!ended && McpServer.over(McpServer.CALLER_RUN.get())) return null; // (hung up for it: hangUp)
        boolean heat = p == heatStopped;
        String why = ended ? EngineTurn.ended(p.exitValue(), heat)
                : "The connection to the model on this phone broke off while it answered: "
                + (broke.getMessage() == null ? broke.toString() : broke.getMessage());
        try {
            LinuxPath.append(Linux.root(c), DIR + "/engine-errors.log", java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS) + " " + why + "\n");
        } catch (java.io.IOException ignored) {
        }
        return heat ? tooHot(c) : why;
    }

    /** What this thread's chat is told when the heat ended its request; its line says it too while its agent tries again. */
    private static String tooHot(Context c) {
        String chat = McpServer.CALLER_CHAT.get();
        if (chat != null && HOT.add(chat)) WatchLink.changed();
        return c.getString(R.string.onphone_too_hot);
    }

    /** The Buddy Engine answers this thread's request. */
    static boolean own() {
        return ownEngine && ANSWERS.get() != null;
    }

    /** The Buddy Engine gave up on this thread's request ("Generation interrupted"): the same with the reason its log has. */
    static String interrupted(Context c) {
        File log = engineLog;
        String reason = log == null ? "" : EngineTurn.reason(tailText(log, 8192));
        if (EngineTurn.stayedHot(reason)) return tooHot(c);
        return EngineTurn.INTERRUPTED + (reason.isEmpty() ? "" : ": " + reason);
    }

    /** This chat's model runs on this phone. */
    static boolean chat(Sessions.Session s) {
        Providers.P p = Providers.of(Models.effective(s));
        return p != null && ID.equals(p.id);
    }

    /** The engine's progress is this chat's: its request is the one being answered (or none is told apart). */
    static boolean serving(String chat) {
        if (waiting(chat)) return false;
        synchronized (SERVING) {
            return SERVING.isEmpty() || SERVING.get(0).equals(chat);
        }
    }

    // ---- the screen stays on while a model on this phone works on an answer (EngineScreen); main thread

    private static final EngineScreen SCREEN = new EngineScreen();

    /** The user's switch beside the temperature's slider. */
    static boolean keepsScreen(Context c) {
        return sp(c).getBoolean("keep_screen", true);
    }

    static void setKeepsScreen(Context c, boolean on) {
        sp(c).edit().putBoolean("keep_screen", on).apply();
        Voice.screenHold();
    }

    /**
     * Is the screen to stay on for a chat that a model on this phone works for? A locked phone slows them all: Buddy's
     * engine to half its speed, and llama.cpp's loses the fast cores. Not for a preload, which is no chat's run. free: see
     * EngineScreen.hold.
     */
    static boolean holdsScreen(Context c, boolean free) {
        boolean runs = false, works = false;
        for (Sessions.Session s : ChatHub.get(c).sessions.all) {
            if (!s.running || !chat(s)) continue;
            runs = true;
            works |= worksFor(s.id);
        }
        return SCREEN.hold(free && keepsScreen(c), runs, works, works ? step(c) : "", android.os.SystemClock.elapsedRealtime());
    }

    /** This chat's request is with the engine, waits for it to be ready, or is tried again on a phone too hot for it. */
    private static boolean worksFor(String chat) {
        if (HOT.contains(chat)) return true;
        synchronized (WAITING) {
            for (Wait w : WAITING) if (chat.equals(w.chat)) return true;
        }
        synchronized (SERVING) {
            return SERVING.contains(chat);
        }
    }

    /** Where the engine is, as a text that changes when it moves (the temperature beside it isn't a move). */
    private static String step(Context c) {
        if (loading != null) return "loading " + loadingSince;
        String[] w = alive() ? status(c) : null;
        return w == null ? "" : w.length < 4 || "idle".equals(w[0]) ? w[0] : w[0] + " " + w[1];
    }

    /** Not held, but to be looked at again (EngineScreen.waits). Asked right after holdsScreen. */
    static boolean screenWaits() {
        return SCREEN.waits();
    }

    /**
     * The brightness for the screen held for it (EngineScreen.brightness): the user's setting is only read. An app that
     * sets its own is dimmed too: Android tells nobody. used: the user talks to Buddy, or a chat asked for the screen.
     */
    static float screenBrightness(Context c, boolean used) {
        long now = android.os.SystemClock.elapsedRealtime();
        android.media.AudioManager am = c.getSystemService(android.media.AudioManager.class);
        used |= am.isMusicActive() || am.getMode() != android.media.AudioManager.MODE_NORMAL; // (a video, a call)
        return SCREEN.brightness(used, android.provider.Settings.System.getInt(c.getContentResolver(),
                android.provider.Settings.System.SCREEN_BRIGHTNESS, 255), now);
    }

    static void screenTouched() {
        SCREEN.touched(android.os.SystemClock.elapsedRealtime());
    }

    // ---- chats that wait for their model, and a preload that makes room for it (EngineTurn)

    /** A chat that waits for its model: its run has begun (run), or its request is here and the engine isn't ready for it. */
    private static final class Wait {
        final String chat, model;
        final boolean run;

        Wait(String chat, String model, boolean run) {
            this.chat = chat;
            this.model = model;
            this.run = run;
        }
    }

    private static final List<Wait> WAITING = new ArrayList<>();

    private static List<String> waitingModels() {
        List<String> models = new ArrayList<>();
        synchronized (WAITING) {
            for (Wait w : WAITING) models.add(w.model);
        }
        return models;
    }

    /**
     * A chat's run begins with this model on this phone: its request comes once its agent has started, seconds later. A
     * preload of another model ends now, and the chat's line says that its model starts. settled(what it returns) when
     * the run is over (its first request has settled it by then, unless none came).
     */
    static Object expect(String chat, String model) {
        Wait w = new Wait(chat, model, true);
        synchronized (WAITING) {
            WAITING.add(w);
        }
        HOT.remove(chat); // (its run before this one)
        makeRoom(model);
        Voice.screenHold();
        return w;
    }

    static void settled(Object wait) {
        synchronized (WAITING) {
            WAITING.remove(wait);
        }
    }

    /** This chat waits for its model, and the engine has another one or none (one still loading: startAndWait sets running last). */
    static boolean waiting(String chat) {
        String now = alive() ? running : "";
        synchronized (WAITING) {
            for (Wait w : WAITING) if (chat.equals(w.chat) && !w.model.equals(now)) return true;
        }
        return false;
    }

    /**
     * Stops the model a preload has the engine work on, for this other one: never while a chat's request is with it (off
     * the caller's thread). One that still loads gives up by itself (startAndWait), which lets the lock go.
     */
    static void makeRoom(String model) {
        new Thread(() -> {
            synchronized (ENGINE_LOCK) { // (no request begins meanwhile: see ensure)
                if (EngineTurn.stopsPreload(running, model, answers.get(), inFlight.get(), waitingModels())) stop();
            }
        }, "onphone-room").start();
    }

    /** Guarded by ENGINE_LOCK: the model ensure starts now is for a preload, not for a chat's answer. */
    private static boolean preload;

    private static boolean givesUp(String model) {
        return EngineTurn.givesUpLoading(model, preload, WarmUp.stopped(), waitingModels());
    }

    static final String PRELOAD_STOPPED = "The preload was stopped.";
    private static final String NO_ENGINE_YET = "The engine couldn't be downloaded: ";

    /** May the same request work in a moment? What ensure() said: the phone is hot, the engine's download failed. */
    static boolean passes(Context c, String err) {
        return err.equals(c.getString(R.string.onphone_too_hot)) || err.equals(PRELOAD_STOPPED) || err.startsWith(NO_ENGINE_YET);
    }

    static void stop() {
        synchronized (ENGINE_LOCK) {
            if (proc != null) end(proc);
            proc = null;
            running = "";
            ownEngine = false;
        }
    }

    private static void end(Process p) {
        ending = p;
        int pid = pidOf(p);
        if (pid > 0) signal(p, pid, SIGCONT); // (halted, it wouldn't end when asked to)
        p.destroy();
        try {
            if (!p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) p.destroyForcibly();
        } catch (InterruptedException ignored) {
        }
    }

    /** stop(), off the caller's thread (the main thread mustn't wait while a model is being started). */
    static void stopLater() {
        new Thread(OnPhone::stop, "onphone-stop").start();
    }

    /** stop() once no answer is under way (up to 15 minutes), off the caller's thread. */
    static void stopWhenIdle() {
        new Thread(() -> {
            while (true) {
                waitIdle(0);
                synchronized (ENGINE_LOCK) { // (a request that began meanwhile finishes first)
                    if (inFlight.get() == 0) {
                        stop();
                        return;
                    }
                }
            }
        }, "onphone-stop").start();
    }

    /** Waits until at most `others` requests are in flight (15 minutes at most: a local answer's own limit). */
    private static void waitIdle(int others) {
        long by = android.os.SystemClock.elapsedRealtime() + 15 * 60_000;
        while (inFlight.get() > others && android.os.SystemClock.elapsedRealtime() < by) {
            try {
                Thread.sleep(250);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    /**
     * Waits for the answers chats wait for, however long they take: after 15 minutes the engine was ended in the middle
     * of one, and Qwen4 can write for longer. (An answer ends when its agent stops or the engine says nothing for long:
     * see Relay.) Not for a preload that is to end, or a run that is over meanwhile.
     */
    private static void waitAnswers() {
        while (answers.get() > 0 && !(preload && WarmUp.givingWay()) && !McpServer.over(McpServer.CALLER_RUN.get())) {
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    /**
     * Engines left from an earlier Buddy process (killed by Android, or updated) hold GBs and the port, and answer
     * health checks: they're found by their command line (this app's own processes) and ended.
     */
    static void killOrphans() {
        synchronized (ENGINE_LOCK) {
            killOrphans0();
        }
    }

    private static void killOrphans0() {
        File[] procs = new File("/proc").listFiles();
        if (procs == null) return;
        int me = android.os.Process.myPid();
        int own = proc != null && proc.isAlive() ? pidOf(proc) : 0;
        if (own == -1) return; // our own engine runs and can't be told apart: none is killed
        for (File p : procs) {
            if (!p.getName().matches("\\d+")) continue;
            int pid = Integer.parseInt(p.getName());
            if (pid == me || pid == own) continue;
            try {
                byte[] b = java.nio.file.Files.readAllBytes(new File(p, "cmdline").toPath());
                String cmd = new String(b, java.nio.charset.StandardCharsets.UTF_8).replace('\0', ' ');
                if ((cmd.contains("llama-server") && cmd.contains("--port " + PORT + " "))
                        || BuddyEngine.orphan(cmd, PORT) || TpuEngine.orphan(cmd, PORT)) android.os.Process.killProcess(pid);
            } catch (Exception ignored) { // another app's process, or gone
            }
        }
    }

    private static int pidOf(Process p) {
        try {
            java.lang.reflect.Field f = p.getClass().getDeclaredField("pid");
            f.setAccessible(true);
            return f.getInt(p);
        } catch (Exception e) {
            return -1;
        }
    }

    /**
     * The engine running with this model (started, or restarted with it): null when it's ready, else why not. Called
     * by the relay before a request goes on, so it may take a minute (a few GB are read from storage).
     */
    /**
     * As below; when it's ready the request counts as one the engine is answering (begin), from inside the lock: an
     * idle stop or a model swap can't come in between. The caller then calls endIfBegun() when its answer is through.
     */
    static String ensure(Context c, String modelId) {
        return ensure(c, modelId, Lite.WARM_ID.equals(McpServer.CALLER_CHAT.get()));
    }

    private static String ensure(Context c, String modelId, boolean forPreload) {
        final String chat = McpServer.CALLER_CHAT.get();
        final Wait mine = forPreload ? null : new Wait(chat, modelId, false);
        if (mine != null) {
            synchronized (WAITING) { // (before the lock: a preload that loads another model holds it, and looks here)
                WAITING.add(mine);
            }
            // (its run ends too, or its agent would ask again and take the engine back)
            if (!WarmUp.model().equals(modelId) && WarmUp.running() && !WarmUp.givingWay()) WarmUp.giveWay(c);
        }
        try {
            synchronized (ENGINE_LOCK) {
                preload = forPreload;
                String err = ensure0(c, modelId);
                if (err == null) begin(forPreload);
                else if (chat != null && err.equals(c.getString(R.string.onphone_too_hot)) && HOT.add(chat)) WatchLink.changed();
                return err;
            }
        } finally {
            if (mine != null) synchronized (WAITING) {
                WAITING.removeIf(w -> w == mine || w.run && w.chat.equals(chat));
            }
        }
    }

    private static String ensure0(Context c, String modelId) {
        touch();
        watchHeat(c);
        final String hot = c.getString(R.string.onphone_too_hot);
        if (mustStop(c)) { // a model works the chip hard: Android closes apps once the phone gets too hot
            if (proc != null) heatStopped = proc;
            stop();
            return hot;
        }
        Model m = model(modelId);
        String gone = gone(c, "@" + ID + "/" + modelId, null);
        if (gone != null) return gone;
        if (m == null) return "No model \"" + modelId + "\" on this phone.";
        if (!Edition.DOWNLOADED_NATIVE && !m.forBuddyEngine) return getEngine(c); // (why not)
        if (!downloaded(c, m)) return m.name + " isn't downloaded. Download it again in Buddy's Settings → Models on this phone.";
        if (m.forBuddyEngine && !buddyEngine(c, m)) return NO_BUDDY_ENGINE; // (before another chat's model is stopped for it)
        if (m.forTpu && !TpuEngine.chip()) return NO_TPU;
        // running with it: used as it is (a health check can be slow while it answers another request)
        if (proc != null && proc.isAlive() && m.id.equals(running)) return null;
        if (mustWait(c)) return hot;
        // another model is answering another chat: that answer finishes first (requests waiting for this lock
        // haven't begun, so they don't count; a preload's is no answer, and isn't waited for)
        if (proc != null && proc.isAlive()) waitAnswers();
        if (preload && WarmUp.givingWay()) return PRELOAD_STOPPED;
        if (McpServer.over(McpServer.CALLER_RUN.get())) return "This chat's run is over."; // (nobody reads it: no model is loaded for it)
        if (mustWait(c)) return hot; // (by now)
        stop();
        killOrphans();
        if (m.forBuddyEngine) return buddyEngine(c, m) ? startBuddy(c, m) : NO_BUDDY_ENGINE; // (never llama.cpp's)
        if (m.forTpu) return startTpu(c, m);
        EngineVersion v = engine(c); // (one pick for the whole of it: the user may pick another meanwhile)
        clearEngines(c, v);
        String err = startOn(c, m, v, hot);
        if (err == null || hot.equals(err) || tested(v) || !EngineVersion.unusable(err)) return err;
        // it doesn't run here with Buddy, whatever the model: the tested one again, unless the user picked another by now
        String back = c.getString(R.string.onphone_llama_back, v.tag, TESTED.tag) + "\n" + err;
        android.util.Log.w("BuddyOnPhone", back);
        if (engine(c).tag.equals(v.tag)) keepEngine(c, TESTED, false, back);
        err = startOn(c, m, TESTED, hot);
        // (without the advice to pick the newest: that may be the one that just failed)
        return err == null || hot.equals(err) ? err : back + "\n" + err.replace("\n" + needsNewer(c, TESTED), "");
    }

    private static String needsNewer(Context c, EngineVersion v) {
        return c.getString(R.string.onphone_llama_needed, v.tag, c.getString(R.string.onphone_llama_newest), c.getString(R.string.onphone_llama));
    }

    /** Starts the model on this llama.cpp, fetched if it's missing: null once it runs, else why not (hot: too warm a phone). */
    private static String startOn(Context c, Model m, EngineVersion v, String hot) {
        if (!engineReady(c, v)) { // missing, or another version than this Buddy's: fetched now
            String err = getEngine(c, v, false, null);
            if (err != null) return NO_ENGINE_YET + err;
        }
        boolean sd = snapdragon(c, v);
        if (sd) shim(c, v);
        String pick = sd ? device(c) : "cpu"; // the plain build has the CPU only
        List<String> order = new ArrayList<>();
        if (!"auto".equals(pick)) order.add(pick);
        else {
            // where it worked last time first (its own note: Buddy's engine says "gpu" or "cpu" for Qwen4 in ran_on,
            // which sent every other model to the CPU after one Qwen4 chat)
            String last = sp(c).getString(startedOn(m), "");
            if ("cpu".equals(last) || "gpu".equals(last) || "npu".equals(last)) order.add(last);
            for (String d : new String[]{"npu", "gpu", "cpu"}) if (!order.contains(d)) order.add(d);
        }
        StringBuilder why = new StringBuilder();
        for (int i = 0; i < order.size(); i++) {
            String d = order.get(i);
            if (!sd && !"cpu".equals(d)) continue; // the plain build has the CPU only
            String err = start(c, m, d, v);
            // a newer version may want more of OpenCL than Buddy's stand-in has: then with the phone's own
            if (oldDriver(err) && !tested(v) && new File(engineDir(c, v), "lib/libOpenCL.so").delete()) {
                sp(c).edit().putString("engine_other_own_opencl", plainMark(v)).apply();
                err = start(c, m, d, v);
            }
            if (err == null) {
                sp(c).edit().putString("ran_on", d).putString(startedOn(m), d).apply();
                return null;
            }
            if (hot.equals(err)) return err;
            why.append(why.length() > 0 ? "\n" : "").append(d.toUpperCase(java.util.Locale.ROOT)).append(": ").append(err);
            // the NPU picked by hand, and the model couldn't be mapped for it (a 6 GB file on a phone's NPU): the
            // engine's own words stay, with what to do under them
            if ("npu".equals(d) && order.size() == 1 && err.contains("fastrpc_mmap")) {
                why.append("\n").append(c.getString(R.string.onphone_npu_too_big, c.getString(R.string.onphone_title),
                        c.getString(R.string.onphone_runs_on), c.getString(R.string.onphone_dev_auto)));
            }
            if (EngineVersion.tooOld(err)) { // (on the other chips too)
                why.append("\n").append(needsNewer(c, v));
                break;
            }
            if (err.contains(EngineVersion.UNKNOWN_LOG)) break;
        }
        // the Snapdragon build couldn't load at all on this phone (an old graphics driver): the plain build, on the CPU
        if (sd && oldDriver(why.toString())) {
            sp(c).edit().putString(plainKey(v), plainMark(v)).apply();
            String err = getEngine(c, v, false, null); // (engineReady is false now: the plain build is fetched)
            if (err != null) return "The model didn't start on this phone.\n" + NO_ENGINE_YET + err;
            err = start(c, m, "cpu", v);
            if (err == null) {
                sp(c).edit().putString("ran_on", "cpu").apply();
                return null;
            }
            if (hot.equals(err)) return err;
            why = tested(v) ? why.append("\nCPU: ").append(err) : new StringBuilder("CPU: ").append(err); // (its own reason decides)
        }
        // (a version the user picked may be why, also where it ended without a word)
        if (!tested(v)) why.append("\n").append(c.getString(R.string.onphone_llama)).append(": ").append(v.tag);
        return "The model didn't start on this phone.\n" + why;
    }

    /**
     * Where the chip a model started on is noted. The models of Buddy's list share a note, as each of them starts wherever
     * another does; one of the user's own has its own, or one that starts only on the CPU would send all the others there.
     */
    private static String startedOn(Model m) {
        return m.own ? "ran_on_auto." + m.id : "ran_on_auto";
    }

    /**
     * The Snapdragon build's lib folder gets Buddy's stand-in libOpenCL.so (native/clshim.c), found before the phone's
     * own: it hands every call to the phone's driver, and one the driver is too old for gives an error instead of
     * stopping the engine from loading (issue #108: an OpenCL 2.0 driver). Kept up to date with Buddy's.
     */
    private static void shim(Context c, EngineVersion v) {
        if (!tested(v) && plainMark(v).equals(sp(c).getString("engine_other_own_opencl", ""))) return; // (see startOn)
        File from = new File(c.getApplicationInfo().nativeLibraryDir, "libbuddyopencl.so");
        File to = new File(engineDir(c, v), "lib/libOpenCL.so");
        if (!from.isFile() || same(from, to)) return;
        File tmp = new File(to.getPath() + ".new");
        try (java.io.InputStream in = new java.io.FileInputStream(from); java.io.OutputStream out = new java.io.FileOutputStream(tmp)) {
            byte[] b = new byte[16384];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
        } catch (java.io.IOException e) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return;
        }
        //noinspection ResultOfMethodCallIgnored
        tmp.renameTo(to);
    }

    /** The same bytes (a 16 KB file: read whole). */
    private static boolean same(File a, File b) {
        if (!b.isFile() || a.length() != b.length()) return false;
        try {
            return java.util.Arrays.equals(java.nio.file.Files.readAllBytes(a.toPath()), java.nio.file.Files.readAllBytes(b.toPath()));
        } catch (java.io.IOException e) {
            return false;
        }
    }

    private static final String[] DEV = {"npu", "HTP0", "gpu", "GPUOpenCL", "cpu", "none"};

    private static String startBuddy(Context c, Model m) {
        File lib = new File(c.getApplicationInfo().nativeLibraryDir);
        File models = new File(dir(c), "models");
        String[] targets = BuddyEngine.targets(device(c), buddyDsp(lib), BuddyEngine.hasOverlay(models));
        // (the NPU picked, for the other models, on a phone whose NPU Buddy's engine can't use: it runs as on Auto)
        if (targets.length == 0) targets = BuddyEngine.targets("auto", buddyDsp(lib), BuddyEngine.hasOverlay(models));
        final boolean mini = BuddyEngine.MINICPM.equals(m.id);
        if (mini) targets = new String[]{"layers"}; // (it runs on the GPU only)
        else if (m.parts.length < 1) return "Buddy Engine needs both Qwen4 model files.";
        File first = new File(models, m.file), second = mini ? null : new File(models, m.parts[0].split(" ")[0]);
        File log = new File(c.getCacheDir(), "onphone.log");
        String key = Secrets.get(c, Providers.secretName(ID));
        if (key == null || key.isEmpty()) return "Missing Buddy Engine API key.";
        // (the engine writes these itself: into files of its own, not through a link)
        for (String n : new String[]{BuddyEngine.STATUS, "engine-prompts.log", "engine-errors.log", "engine-cache", BuddyEngine.MINICPM_CACHE, BuddyEngine.prompts(BuddyEngine.MINICPM)}) {
            File f = new File(dir(c), n);
            if (Linux.isLink(f)) f.delete();
        }
        writeSkinLimit(c);
        StringBuilder errors = new StringBuilder();
        loadingOwn = true;
        loading = m.name;
        loadingSince = android.os.SystemClock.elapsedRealtime();
        try {
            for (String target : targets) {
                loadingOn = "layers".equals(target) ? "gpu" : "gpu".equals(target) ? "hybrid" : "npu".equals(target) ? "cpu_npu" : target;
                int experts = BuddyEngine.experts(m.id, expertMemory(c), freeMemory(c) >> 20);
                ProcessBuilder pb = mini ? BuddyEngine.launchMiniCpm(lib, first, PORT, think(c), key, experts)
                        : BuddyEngine.launch(lib, first, second, PORT, target, think(c), key, experts);
                String err = startAndWait(c, m, pb.redirectOutput(log), log);
                if (err == null) {
                    ownEngine = true;
                    sp(c).edit().putString("ran_on", loadingOn).apply();
                    return null;
                }
                if (PRELOAD_STOPPED.equals(err) || c.getString(R.string.onphone_too_hot).equals(err)) return err;
                errors.append(target).append(": ").append(err).append("\n");
            }
            return errors.toString();
        } finally {
            loading = null;
        }
    }

    private static String startTpu(Context c, Model m) {
        if (!TpuEngine.ready(c)) {
            String err = getTpu(c, false);
            if (err != null) return NO_ENGINE_YET + err;
        }
        String key = Secrets.get(c, Providers.secretName(ID));
        if (key == null || key.isEmpty()) return "The model's key is missing. Open Buddy's Settings → Models on this phone.";
        File log = new File(c.getCacheDir(), "onphone.log");
        loadingOwn = false;
        lastSpeed = null;
        loading = m.name;
        loadingOn = "npu";
        loadingSince = android.os.SystemClock.elapsedRealtime();
        try {
            String err = startAndWait(c, m, TpuEngine.launch(c, new File(dir(c), "models/" + m.file), PORT, key).redirectOutput(log), log);
            if (err != null) return PRELOAD_STOPPED.equals(err) || c.getString(R.string.onphone_too_hot).equals(err) ? err
                    : "The model didn't start on this phone.\nTPU: " + err;
            sp(c).edit().putString("ran_on", "npu").apply();
            brake(c.getApplicationContext(), proc);
            return null;
        } finally {
            loading = null;
        }
    }

    private static String start(Context c, Model m, String device, EngineVersion v) {
        File engine = engineDir(c, v);
        String dev = "none";
        for (int i = 0; i < DEV.length; i += 2) if (DEV[i].equals(device)) dev = DEV[i + 1];
        List<String> cmd = new ArrayList<>();
        cmd.add("/system/bin/linker64"); // Android runs a downloaded program only through its own loader
        cmd.add(new File(engine, "bin/llama-server").getAbsolutePath());
        String[] args = {"-m", new File(dir(c), "models/" + m.file).getAbsolutePath(), "--host", "127.0.0.1",
                "--port", String.valueOf(PORT), "--jinja", "-c", String.valueOf(m.context), "-np", "1",
                "--alias", m.id, "--no-webui",
                // its progress is logged once a batch: 512 tokens (the default 2048 said nothing for minutes on a slow
                // phone's CPU; measured on a Snapdragon 8 Gen 3: the same speed, 121 against 120 tokens a second)
                "-b", "512",
                // its log then says how many tokens a request has, which nothing else tells (see SlotProgress); a few
                // lines more a request, none of them the request's text
                "-lv", "4",
                // small models can think in circles (Qwen3.5 2B spent 7 minutes on a chat's title): capped, and since
                // the engine answers one request at a time, the chat's own request no longer waits behind it. (One that
                // can't think takes these too: on or off only goes to its chat template, which doesn't look at it, and the
                // cap holds between the marks for thinking a template has. Read in b12800's source.)
                "--reasoning", think(c) ? "on" : "off",
                "--reasoning-budget", "512", "--reasoning-budget-message", " Enough thinking: answer now."};
        for (String a : args) cmd.add(a);
        // run from its library folder: the plain build (phones without Snapdragon) loads its CPU code from the
        // program's folder or the current one, and through linker64 the program's folder is /system/bin (issue #67:
        // "no backends are loaded" on a Pixel)
        ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true).directory(new File(engine, "lib"));
        java.util.Collections.addAll(pb.command(), "-dev", dev, "-ngl", "none".equals(dev) ? "0" : "99");
        CpuPlan plan = "none".equals(dev) ? cpuPlan() : null;
        if (plan != null) pb.command().addAll(plan.args());
        String lib = new File(engine, "lib").getAbsolutePath();
        // /vendor/lib64 has the GPU's and the NPU's libraries (libOpenCL, libcdsprpc). The system's own folder comes
        // before it: some phones keep an older libc++.so in /vendor/lib64, and with that folder first the system's
        // liblog.so got it and the engine didn't start on any chip ("cannot locate symbol … referenced by
        // /system/lib64/liblog.so", a realme on Android 17: issue #108)
        pb.environment().put("LD_LIBRARY_PATH", lib + ":/system/lib64:/vendor/lib64");
        pb.environment().put("ADSP_LIBRARY_PATH", lib); // the NPU's half, which it loads from here
        pb.environment().put("GGML_HEXAGON_HOSTBUF", "0"); // else an app can't map the model for the NPU
        // the NPU's default is "burst" (top clocks, its own slowing down off): for benchmarks. A chat runs for minutes,
        // on a phone that's maybe charging: a mode that may slow down as the chip warms (a phone got too hot with burst)
        pb.environment().put("GGML_HEXAGON_POWER_MODE", "sustained_high_performance");
        pb.environment().put("LLAMA_API_KEY", Secrets.get(c, Providers.secretName(ID)));
        File log = new File(c.getCacheDir(), "onphone.log");
        pb.redirectOutput(log);
        loadingOwn = false;
        lastSpeed = null; // (another model's)
        loading = m.name;
        loadingOn = device;
        loadingSince = android.os.SystemClock.elapsedRealtime();
        try {
            String err = startAndWait(c, m, pb, log);
            if (err == null) brake(c.getApplicationContext(), proc);
            return err;
        } finally {
            loading = null;
        }
    }

    private static String startAndWait(Context c, Model m, ProcessBuilder pb, File log) {
        engineLog = log;
        try {
            proc = pb.start();
            proc.getOutputStream().close();
        } catch (Exception e) {
            proc = null;
            return String.valueOf(e.getMessage());
        }
        boolean listens = false; // (another app may have the port: nothing goes there before the engine says it's its own)
        long by = android.os.SystemClock.elapsedRealtime() + 180_000, unsure = 0; // (unsure: since when something answers there)
        while (android.os.SystemClock.elapsedRealtime() < by) {
            if (!proc.isAlive()) {
                boolean heat = proc == heatStopped;
                proc = null;
                return heat ? c.getString(R.string.onphone_too_hot) : tail(log);
            }
            if (!listens) listens = EngineTurn.listens(tailText(log, 1 << 20), PORT);
            if (listens && healthy() && proc.isAlive()) {
                running = m.id;
                return null;
            }
            if (!listens && healthy()) {
                if (unsure == 0) unsure = android.os.SystemClock.elapsedRealtime();
                else if (android.os.SystemClock.elapsedRealtime() - unsure > 20_000) break;
            } else unsure = 0;
            try {
                for (int i = 0; i < 5; i++) {
                    if (givesUp(m.id)) { // (it only read its files so far: ended at once)
                        proc.destroyForcibly();
                        stop();
                        return PRELOAD_STOPPED;
                    }
                    Thread.sleep(100);
                }
            } catch (InterruptedException e) {
                break;
            }
        }
        stop();
        return unsure > 0 ? EngineVersion.UNKNOWN_LOG : "It didn't get ready in 3 minutes.";
    }

    private static boolean healthy() {
        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL("http://127.0.0.1:" + PORT + "/health").openConnection();
            con.setConnectTimeout(1000);
            con.setReadTimeout(2000);
            con.setRequestProperty("Connection", "close"); // (never kept for a later engine's requests)
            return con.getResponseCode() == 200;
        } catch (Exception e) {
            return false;
        } finally {
            if (con != null) con.disconnect();
        }
    }

    /**
     * Connects to the engine p. It has the port for as long as it runs, so one that still runs now is what answered; else
     * another app may have, and nothing is sent.
     */
    private static void connect(HttpURLConnection con, Process p) throws java.io.IOException {
        con.connect();
        if (p != null && p.isAlive()) return;
        con.disconnect();
        throw new java.io.IOException("The engine has ended.");
    }

    /** The same for the engine that answers this thread's request (see ensure). */
    static void connect(HttpURLConnection con) throws java.io.IOException {
        connect(con, ANSWERS.get());
    }

    // ------------------------------------------------------------------ what it's doing (the chat's line, Running now)

    /** The model being started (loaded into memory), on which chip, since when; null when none is. */
    private static volatile String loading, loadingOn;
    /** It is the Buddy Engine that loads it. */
    private static volatile boolean loadingOwn;
    private static volatile long loadingSince;

    /** This chat's model waits for the phone to cool down. */
    static boolean paused(String chat) {
        if (loading != null) return false;
        if (HOT.contains(chat)) return true;
        synchronized (SERVING) {
            return held && SERVING.contains(chat);
        }
    }

    /**
     * workLine for a chat's own line: a model loading (every chat waits for it), its own model not there yet (its agent
     * is starting, or another model is still being stopped or answers another chat), or its request being answered.
     */
    static String workLine(Context c, String chat) {
        if (paused(chat)) return c.getString(R.string.engine_note_cooling);
        if (loading == null && waiting(chat))
            return c.getString(answers.get() > 0 ? R.string.ready_busy : R.string.onphone_prepare_starting);
        return loading != null || serving(chat) ? workLine(c) : null;
    }

    /**
     * What the engine is doing for the request it's answering, in words for the chat's line and the Running now sheet:
     * loading the model, reading the request, or writing the answer. Null when it isn't working on one.
     */
    static String workLine(Context c) {
        String name = loading;
        long now = android.os.SystemClock.elapsedRealtime();
        if (name != null) {
            return c.getString(R.string.onphone_work_loading, name, chip(c, loadingOn), Rules.Rule.duration(c, (int) ((now - loadingSince) / 1000)));
        }
        if (!alive() || inFlight.get() == 0) return null;
        if (held) return c.getString(R.string.engine_note_cooling);
        String live = liveLine(c);
        if (live != null) return live;
        return c.getString(R.string.onphone_work_reading_start);
    }

    /** Last speed shown, kept on screen until the engine reports a new one (the line never drops it). */
    private static volatile String lastSpeed;

    /**
     * The running engine's status, in words: "reading <done> <total> <tok/s> <s> …", "writing <tokens> <tok/s> <s> …" or
     * "idle …" (see SlotProgress.line). The Buddy Engine rewrites a file with it after every step; llama.cpp's server is
     * asked (see watchSlots). Null when there is none.
     */
    private static String[] status(Context c) {
        if (!ownEngine) {
            if (!alive() || inFlight.get() == 0) return null;
            watchSlots(c);
            return SLOTS.line(worked(), skinNow, held).split(" ");
        }
        String s = LinuxPath.tail(Linux.root(c), DIR + "/" + BuddyEngine.STATUS, 256);
        return s == null ? null : s.trim().split("\\s+");
    }

    private static final SlotProgress SLOTS = new SlotProgress();
    private static final Object SLOTS_LOCK = new Object();
    private static boolean slotsWatched;
    /** When a screen last asked for llama.cpp's progress (elapsedRealtime). */
    private static volatile long slotsAsked;
    private static final long SLOTS_MS = 500, SLOTS_UNSEEN_MS = EngineScreen.LOOK_MS + 2000; // (the screen's hold asks that often)

    /**
     * Asks llama.cpp's server twice a second what it is doing, while it answers a request and a screen shows it (one that
     * does asks again and again: nobody for some seconds, and this ends). It answers between two batches, so a slow
     * phone's answer can take a while: off the screens' thread.
     */
    private static void watchSlots(Context c) {
        slotsAsked = android.os.SystemClock.elapsedRealtime();
        final Context app = c.getApplicationContext();
        synchronized (SLOTS_LOCK) {
            if (slotsWatched) return;
            slotsWatched = true;
        }
        new Thread(() -> {
            final String key = Secrets.get(app, Providers.secretName(ID));
            while (true) {
                synchronized (SLOTS_LOCK) { // (ended in here, so a screen that asks just then starts it again)
                    if (ownEngine || !alive() || inFlight.get() == 0
                            || android.os.SystemClock.elapsedRealtime() - slotsAsked > SLOTS_UNSEEN_MS) {
                        SLOTS.clear();
                        slotsWatched = false;
                        return;
                    }
                }
                skinNow = skin();
                if (held) { // (a halted server answers nobody)
                    android.os.SystemClock.sleep(SLOTS_MS);
                    continue;
                }
                SlotProgress.Slot s = SlotProgress.parse(slots(key));
                File log = engineLog;
                long paused;
                synchronized (HELD_LOCK) {
                    paused = heldMs - heldBefore;
                }
                SLOTS.look(s, log == null ? null : tailText(log, 16384), worked(), paused);
                android.os.SystemClock.sleep(SLOTS_MS);
            }
        }, "onphone-slots").start();
    }

    /** The server's /slots answer, or null. */
    private static String slots(String key) {
        Process p = proc;
        if (running.isEmpty()) return null; // (being started: the port isn't known to be its own yet)
        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL("http://127.0.0.1:" + PORT + "/slots").openConnection();
            con.setConnectTimeout(1000);
            con.setReadTimeout(20_000);
            con.setRequestProperty("Authorization", "Bearer " + key);
            connect(con, p);
            if (con.getResponseCode() != 200) return null;
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            try (java.io.InputStream in = con.getInputStream()) {
                byte[] b = new byte[8192];
                for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
            }
            return out.toString("UTF-8");
        } catch (Exception e) {
            return null;
        } finally {
            if (con != null) con.disconnect();
        }
    }

    private static volatile double skinNow = Double.NaN;
    private static File[] skinSensors;

    /** The phone's skin temperature in °C, from the sensor the Buddy Engine goes by; NaN where there is none to read. (Slots' thread.) */
    private static double skin() {
        File[] at = skinSensors;
        if (at == null) {
            List<File> found = new ArrayList<>();
            File[] zones = new File("/sys/class/thermal").listFiles();
            if (zones != null) for (File z : zones)
                if (z.getName().startsWith("thermal_zone") && "skin-msm-therm".equals(SlotProgress.sensor(new File(z, "type"))))
                    found.add(new File(z, "temp"));
            skinSensors = at = found.toArray(new File[0]);
        }
        double skin = Double.NaN;
        for (File f : at) {
            try {
                double t = Integer.parseInt(SlotProgress.sensor(f)) / 1000.0;
                if (t >= -20 && t <= 150 && !(t <= skin)) skin = t;
            } catch (NumberFormatException ignored) {
            }
        }
        return skin;
    }

    /** The running engine's status in words for a line. Null when there is none or it says idle. */
    private static String liveLine(Context c) {
        String[] w = status(c);
        if (w == null) return null;
        try {
            java.text.NumberFormat n = java.text.NumberFormat.getIntegerInstance();
            if (w.length >= 5 && "reading".equals(w[0])) {
                int done = Integer.parseInt(w[1]), total = Integer.parseInt(w[2]);
                double r = Double.parseDouble(w[3]);
                if (r > 0) lastSpeed = rate(r);
                int left = r > 0 ? (int) Math.round((total - done) / r) : 0;
                String line = left > 0
                        ? c.getString(R.string.onphone_work_reading, (int) Math.floor(100.0 * done / Math.max(1, total)), n.format(done), n.format(total), Rules.Rule.duration(c, left))
                        : c.getString(R.string.onphone_work_reading_start);
                return heat(c, w, 5, lastSpeed == null ? line : line + " · " + c.getString(R.string.onphone_work_speed, lastSpeed));
            }
            if (w.length >= 4 && "writing".equals(w[0])) {
                double r = Double.parseDouble(w[2]);
                if (r > 0) lastSpeed = rate(r);
                String line = c.getString(R.string.onphone_work_writing, Rules.Rule.duration(c, (int) Double.parseDouble(w[3])));
                return heat(c, w, 4, lastSpeed == null ? line : line + " · " + c.getString(R.string.onphone_work_speed, lastSpeed));
            }
        } catch (NumberFormatException ignored) {
        }
        return null;
    }

    /** What the engine is doing now, as the progress card and the Running now sheet draw it. */
    static final class Progress {
        /** "loading", "reading", "writing", "preparing" (a warm-up) or "idle". */
        String phase = "idle";
        /** reading, preparing: tokens read so far of total; writing: done = tokens written. */
        int done, total;
        /** This request's prompt: how many of its tokens a saved state gave, and its size (0: not known). */
        int reused, prompt;
        /** The model's window in tokens, for the request and its answer together (0: not known). */
        int context;
        double tps, seconds, skin = Double.NaN;
        boolean cooling;
        /** The skin temperature the engine pauses at; 0: this engine neither slows down nor pauses for it (llama.cpp's). */
        int limit = 53;
        /** The speed over the last minutes, oldest first (one a second while it works). */
        float[] speeds = new float[0];
    }

    private static final java.util.ArrayDeque<Float> SPEEDS = new java.util.ArrayDeque<>();
    private static long speedAt;
    private static String speedPhase = "";

    /** Null when no model is loaded or loading. */
    static Progress progress(Context c) {
        Progress p = new Progress();
        p.limit = loading != null ? (loadingOwn ? skinLimit(c) : 0) : ownEngine ? skinLimit(c) : 0;
        p.context = loading == null && ownEngine ? BuddyEngine.CONTEXT : 0;
        long now = android.os.SystemClock.elapsedRealtime();
        if (loading != null) {
            p.phase = "loading";
            p.seconds = (now - loadingSince) / 1000.0;
            return p;
        }
        if (!alive()) return null;
        String[] w = status(c);
        if (w == null) return p;
        try {
            int at; // where "<skin> <cooling> <reused> <prompt> <limit>" starts
            if (w.length >= 5 && ("reading".equals(w[0]) || "preparing".equals(w[0]))) {
                p.phase = w[0];
                p.done = Integer.parseInt(w[1]);
                p.total = Integer.parseInt(w[2]);
                p.tps = Double.parseDouble(w[3]);
                p.seconds = Double.parseDouble(w[4]);
                at = 5;
            } else if (w.length >= 4 && "writing".equals(w[0])) {
                p.phase = w[0];
                p.done = Integer.parseInt(w[1]);
                p.tps = Double.parseDouble(w[2]);
                p.seconds = Double.parseDouble(w[3]);
                at = 4;
            } else at = 1;
            if (w.length > at) p.skin = Double.parseDouble(w[at]);
            if (w.length > at + 1) p.cooling = "1".equals(w[at + 1]);
            if (w.length > at + 3) {
                p.reused = Integer.parseInt(w[at + 2]);
                p.prompt = Integer.parseInt(w[at + 3]);
            }
        } catch (NumberFormatException ignored) {
        }
        // a chat's request the engine hasn't begun yet shows as idle in the file: the phase before reading
        synchronized (SPEEDS) {
            boolean works = !"idle".equals(p.phase);
            if (!works || !p.phase.equals(speedPhase) && !"writing".equals(p.phase)) SPEEDS.clear();
            speedPhase = p.phase;
            if (works && p.tps > 0 && now - speedAt >= 1000) {
                speedAt = now;
                SPEEDS.addLast((float) p.tps);
                while (SPEEDS.size() > 120) SPEEDS.removeFirst();
            }
            p.speeds = new float[SPEEDS.size()];
            int i = 0;
            for (Float v : SPEEDS) p.speeds[i++] = v;
        }
        return p;
    }

    /** How warm the phone may get before the engine pauses (its skin temperature, 45 to 55 °C; the user's slider). */
    static int skinLimit(Context c) {
        return Math.max(45, Math.min(55, sp(c).getInt("skin_limit", 53)));
    }

    static void setSkinLimit(Context c, int limit) {
        sp(c).edit().putInt("skin_limit", Math.max(45, Math.min(55, limit))).apply();
        writeSkinLimit(c);
    }

    /** The file the engine reads the limit from, every second (BuddyEngine.launch names it). */
    static void writeSkinLimit(Context c) {
        if (!dir(c).isDirectory()) return;
        try {
            LinuxPath.write(Linux.root(c), DIR + "/" + BuddyEngine.LIMIT, skinLimit(c) + "\n", 0600);
        } catch (java.io.IOException ignored) {
        }
    }

    /** Qwen4 is on this phone, with the engine that runs it. */
    static boolean hasQwen4(Context c) {
        Model m = model(BuddyEngine.ID);
        return m != null && downloaded(c, m) && buddyEngine(c, m);
    }

    /** The models here that Buddy's own engine runs, by short names ("" when there is none; in Buddy Code always Qwen4). */
    static String ownModels(Context c) {
        StringBuilder s = new StringBuilder();
        for (Model m : MODELS) if (m.forBuddyEngine && downloaded(c, m) && buddyEngine(c, m)) s.append(s.length() > 0 ? " / " : "").append(m.name.split(" ")[0]);
        return s.toString();
    }

    /** This model runs on the Buddy Engine's GPU path here (what the warm-up and its card are for). */
    static boolean warmable(Context c, String id) {
        if (BuddyEngine.MINICPM.equals(id)) {
            Model m = model(id);
            return m != null && downloaded(c, m) && buddyEngine(c, m);
        }
        if (!BuddyEngine.ID.equals(id) || !hasQwen4(c)) return false;
        // (the path that keeps saved states: with the expert file, and Auto or GPU picked)
        String[] targets = BuddyEngine.targets(device(c), buddyDsp(new File(c.getApplicationInfo().nativeLibraryDir)),
                BuddyEngine.hasOverlay(new File(dir(c), "models")));
        return targets.length > 0 && "layers".equals(targets[0]);
    }

    /**
     * The warm-up's progress (status "preparing <done> <total> <tok/s> <s> [skin cooling]"): percent done, or -1 when
     * the engine isn't preparing.
     */
    static int preparing(Context c) {
        String s = LinuxPath.tail(Linux.root(c), DIR + "/" + BuddyEngine.STATUS, 256);
        if (s == null) return -1;
        String[] w = s.trim().split("\\s+");
        try {
            if (w.length >= 3 && ("preparing".equals(w[0]) || "reading".equals(w[0])))
                return (int) Math.floor(100.0 * Integer.parseInt(w[1]) / Math.max(1, Integer.parseInt(w[2])));
        } catch (NumberFormatException ignored) {
        }
        return -1;
    }

    /** The engine status line's first word ("reading", "writing", "idle", ...) if written since that time, else "". */
    static String statusWord(Context c, long sinceMillis) {
        File f = new File(dir(c), BuddyEngine.STATUS);
        String t = f.lastModified() < sinceMillis ? null : LinuxPath.tail(Linux.root(c), DIR + "/" + BuddyEngine.STATUS, 256);
        if (t == null) return "";
        t = t.trim();
        int sp = t.indexOf(' ');
        return sp < 0 ? t : t.substring(0, sp);
    }

    /**
     * What a new chat of this kind is told before its own words: Buddy's instructions and the tools, as a checksum. A saved
     * start is of use as long as this stays: across an update of Buddy that changes nothing in them, and not once a tool
     * was switched off. ("" while it can't be told.)
     */
    static String told(Context c, boolean dev) {
        BuddyCore core = BuddyCore.get();
        if (core == null) return "";
        try {
            Sessions.Session s = new Sessions.Session(Lite.WARM_ID, "opencode");
            s.model = "@" + ID + "/" + BuddyEngine.ID; // (the same for each of the engine's models)
            s.dev = dev;
            s.lite = true;
            java.util.zip.CRC32 crc = new java.util.zip.CRC32();
            for (String part : new String[]{Lite.filter(ToolSwitch.filter(core, core.tools.list()), s).toString(),
                    Helper.prompt(c, "lite-prompt.md"), String.valueOf(dev)})
                crc.update(part.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return Long.toHexString(crc.getValue());
        } catch (Exception e) {
            return "";
        }
    }

    private static final java.util.Map<Boolean, String> TOLD = new java.util.HashMap<>();
    private static long toldAt;

    /** As told, asked every second by a page: worked out again after ten. */
    private static String toldNow(Context c, boolean dev) {
        synchronized (TOLD) { // (not the class's lock: sync holds that while it writes)
            long now = android.os.SystemClock.elapsedRealtime();
            if (now - toldAt > 10_000) {
                TOLD.clear();
                toldAt = now;
            }
            String t = TOLD.get(dev);
            if (t == null) TOLD.put(dev, t = told(c, dev));
            return t;
        }
    }

    private static String toldKey(String id, boolean dev) {
        return "told." + id + (dev ? ".linux" : ".phone");
    }

    /** A chat (or a preload) on this model sends its instructions to the engine, which keeps them: these are the ones. */
    static void tells(Context c, String id, Sessions.Session s) {
        if (!BuddyEngine.runs(id) || s == null || !Lite.on(s) || s.team != null) return;
        String now = told(c, s.dev);
        if (!now.equals(sp(c).getString(toldKey(id, s.dev), ""))) sp(c).edit().putString(toldKey(id, s.dev), now).apply();
    }

    /** One line in engine-warmup.log (the onphone folder): what the warm-up decided, for checking from Linux. */
    static void warmUpLog(Context c, String line) {
        try {
            LinuxPath.append(Linux.root(c), DIR + "/engine-warmup.log", new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.ROOT).format(new java.util.Date())
                    + " " + line + "\n");
        } catch (java.io.IOException ignored) {
        }
    }

    /** The engine is loading a model now. */
    static boolean loading() {
        return loading != null;
    }

    /**
     * Since when this phone has the engine it has now: saved starts older than that were written by another engine,
     * which this one can't use. By the engine's file, not Buddy's install time: an update of Buddy that brings the
     * same engine keeps every saved start (and its card said "not ready" after each one).
     */
    static long installedAt(Context c) {
        File bin = new File(c.getApplicationInfo().nativeLibraryDir, BuddyEngine.BINARY);
        android.content.SharedPreferences sp = sp(c);
        // (its size and a checksum of its bytes: a few ms once per install, kept with the file's own stamp)
        String at = bin.length() + ":" + bin.lastModified();
        if (at.equals(sp.getString("engine_file", ""))) return sp.getLong("engine_since", 0);
        String print = String.valueOf(bin.length());
        try (java.io.InputStream in = new java.io.FileInputStream(bin)) {
            java.util.zip.CRC32 crc = new java.util.zip.CRC32();
            byte[] b = new byte[65536];
            for (int n; (n = in.read(b)) > 0; ) crc.update(b, 0, n);
            print += ":" + crc.getValue();
        } catch (java.io.IOException e) {
            return sp.getLong("engine_since", 0);
        }
        long since = sp.getLong("engine_since", 0);
        String before = sp.getString("engine_print", "");
        // (the first time this is kept: what the Buddy before went by, the install its last warm-up was done for)
        if (before.isEmpty()) since = sp.getLong("warmed_for", System.currentTimeMillis());
        else if (!print.equals(before)) since = System.currentTimeMillis();
        sp.edit().putString("engine_file", at).putString("engine_print", print).putLong("engine_since", since).apply();
        return since;
    }

    /**
     * Which kinds of this model's chats have a saved start this engine can use: [0] with the phone tools only, [1] with Linux
     * tools as well. From the engine's own records: a saved state (engine-cache, its token count in the .tokens file
     * beside it) belongs to the prompt the log (engine-prompts.log) shows cut at that many tokens, and that line names
     * the prompt's tools. Only the latest request of each kind counts, and only while a new chat would be told
     * the same as that one (see told): with other instructions or tools it can't use the state.
     */
    static boolean[] preloaded(Context c, String id) {
        boolean[] has = new boolean[2];
        File cache = new File(dir(c), BuddyEngine.cache(id));
        // (the engine sets a state's time when it saves it and when a request starts from it; another engine can't use it)
        long since = installedAt(c);
        java.util.HashSet<Long> saved = new java.util.HashSet<>();
        for (int i = 0; i < 3; i++) {
            String name = i == 0 ? "buddy-system" : "buddy-system-" + i;
            File state = new File(cache, name + ".bps"), tokens = new File(cache, name + ".tokens");
            if (state.isFile() && state.lastModified() >= since && tokens.length() > 16) saved.add((tokens.length() - 16) / 4);
        }
        if (saved.isEmpty()) return has;
        // the cut of each kind's latest request (lines come oldest first; -1: none)
        long[] cut = {-1, -1};
        String prompts = LinuxPath.tail(Linux.root(c), DIR + "/" + BuddyEngine.prompts(id), 131072);
        for (String line : (prompts == null ? "" : prompts).split("\n")) {
            int at = line.indexOf(" cut="), tools = line.indexOf(" tools="), first = line.indexOf(' ');
            if (at < 0 || tools < 0 || first < 0) continue;
            int end = line.indexOf(' ', at + 5);
            String list = line.substring(tools);
            int kind = list.contains(":shell(") || list.contains(",shell(") ? 1 : 0;
            try {
                cut[kind] = Long.parseLong(line.substring(at + 5, end < 0 ? line.length() : end));
            } catch (NumberFormatException e) {
                cut[kind] = -1;
            }
        }
        for (int k = 0; k < 2; k++) {
            if (cut[k] <= 0 || !saved.contains(cut[k])) continue;
            String then = sp(c).getString(toldKey(id, k == 1), "");
            has[k] = !then.isEmpty() && then.equals(toldNow(c, k == 1));
        }
        return has;
    }

    private static byte[] readAll(java.io.InputStream in) throws java.io.IOException {
        if (in == null) return new byte[0];
        try {
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
            return o.toByteArray();
        } finally {
            in.close();
        }
    }

    /** The phone's skin temperature (fields at, at + 1 of the engine's line: degrees C, cooling pause 0/1) appended live. */
    private static String heat(Context c, String[] w, int at, String line) {
        if (w.length <= at) return line;
        try {
            double t = Double.parseDouble(w[at]);
            if (!Double.isNaN(t)) {
                java.text.NumberFormat f = java.text.NumberFormat.getNumberInstance();
                f.setMaximumFractionDigits(1);
                f.setMinimumFractionDigits(1);
                line += " · " + c.getString(R.string.onphone_work_temp, f.format(t));
            }
        } catch (NumberFormatException ignored) {
        }
        if (w.length > at + 1 && "1".equals(w[at + 1])) line += " · " + c.getString(R.string.onphone_work_cooling);
        return line;
    }

    /** A tokens-per-second figure with one decimal in the user's locale. */
    private static String rate(double r) {
        java.text.NumberFormat f = java.text.NumberFormat.getNumberInstance();
        f.setMinimumFractionDigits(1);
        f.setMaximumFractionDigits(1);
        return f.format(r);
    }

    /** The engine is loading a model or answering a request now (not idle between an agent's requests). */
    static boolean busy() {
        return loading != null || inFlight.get() > 0;
    }

    /** When the engine last showed it's moving (its log grew, or a model began loading), as elapsedRealtime; 0: never. */
    static long movedAt(Context c) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (loading != null || held) return now;
        if (!alive()) return 0;
        // (llama.cpp's server also logs a line when it is asked with nothing to do: while it is asked, its counts say it)
        if (!ownEngine && now - slotsAsked < SLOTS_UNSEEN_MS && SLOTS.changed() > 0) return SLOTS.changed() + now - worked();
        File log = engineLog != null ? engineLog : new File(c.getCacheDir(), "onphone.log");
        long age = System.currentTimeMillis() - log.lastModified();
        return age < 0 ? now : now - age;
    }

    private static String chip(Context c, String device) {
        if ("adaptive".equals(device)) return chip(c, "hybrid") + " + " + chip(c, "npu");
        if ("cpu_npu".equals(device)) return chip(c, "cpu") + " + " + chip(c, "npu");
        if ("hybrid".equals(device)) return chip(c, "cpu") + " + " + chip(c, "gpu");
        return c.getString("npu".equals(device) ? R.string.onphone_dev_npu : "gpu".equals(device) ? R.string.onphone_dev_gpu
                : R.string.onphone_dev_cpu);
    }

    /** The chip the engine runs on now, in words ("the CPU"), or null when it isn't running. */
    static String runningOn(Context c) {
        if (!alive() || running.isEmpty()) return null;
        Model m = model(running);
        return c.getString(R.string.onphone_work_running, m == null ? running : m.name, chip(c, ranOn(c)));
    }

    /** The last bytes of a file, as text ("" if it can't be read). */
    private static String tailText(File f, int bytes) {
        try (java.io.RandomAccessFile r = new java.io.RandomAccessFile(f, "r")) {
            long len = r.length(), from = Math.max(0, len - bytes);
            byte[] b = new byte[(int) (len - from)];
            r.seek(from);
            r.readFully(b);
            return new String(b, java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            return "";
        }
    }

    /**
     * The end of the engine's log: why it stopped. (Parakeet's helper's too.) Only the end is read: how long a log gets
     * is up to the model's file as well.
     */
    static String tail(File log) {
        return log.canRead() ? EngineTurn.why(tailText(log, 1 << 16)) : "it stopped";
    }
}
