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
 */
final class OnPhone {
    /** The service's id in Providers. */
    static final String ID = "onphone";
    /** Where the engine listens (127.0.0.1 only, with a key of its own). */
    static final int PORT = 8772;
    /** The context the engine gives a chat (most models): OpenCode keeps 16k of it free for the answer. */
    static final int CONTEXT = 49152;

    /** llama.cpp's release: the Snapdragon build (CPU, Adreno GPU, Hexagon NPU), or the plain one for other phones. */
    static final String ENGINE = "b12800";
    private static final String ENGINE_URL = "https://github.com/ggml-org/llama.cpp/releases/download/" + ENGINE + "/llama-"
            + ENGINE + "-bin-android-arm64";
    private static final String SNAPDRAGON_SHA = "e836a0eca9116079a9293b222bcbc668bc8f5f8806bb878fcde5508d0da78fb8",
            PLAIN_SHA = "62ca4badf855f7ce0645f14afb4dd0902844ef40517bdef906b1d2ca96b6d138";
    private static final long SNAPDRAGON_SIZE = 71048727L, PLAIN_SIZE = 82955117L;

    /** A model Buddy offers: tested with the engine and Buddy's tools. */
    static final class Model {
        final String id, name, file, url, sha256, license;
        final long size;
        /** The context it runs with: tested to start on the NPU (a bigger one can't be mapped for it from an app). */
        final int context;
        /** Its strings: what it's good for (R.string). */
        final int note;

        Model(String id, String name, String repo, String rev, String file, long size, String sha256, String license, int note,
              int context) {
            this.id = id;
            this.context = context;
            this.name = name;
            this.file = file;
            // (a repo given as an address is taken as it is: a test build fetches a model that isn't published yet
            // from a file server on this phone)
            this.url = repo.startsWith("http") ? repo + "/" + file : "https://huggingface.co/" + repo + "/resolve/" + rev + "/" + file;
            this.size = size;
            this.sha256 = sha256;
            this.license = license;
            this.note = note;
        }
    }

    /**
     * Is this model offered in the list? Not one fetched from a file server on this phone (a test entry: nobody
     * else has that server) unless it's downloaded already.
     */
    static boolean offered(android.content.Context c, Model m) {
        return !local(m) || downloaded(c, m);
    }

    /** Fetched from a server on this phone (127.0.0.1), not from Hugging Face. */
    static boolean local(Model m) {
        return m.url.startsWith("http://127.0.0.1:") || m.url.startsWith("http://localhost:");
    }

    static final Model[] MODELS = {
            new Model("gemma-4-e2b", "Gemma 4 E2B", "google/gemma-4-E2B-it-qat-q4_0-gguf",
                    "675cff42a74c774d6cb76f76d8eacb49b48c9b93", "gemma-4-E2B_q4_0-it.gguf", 3349516256L,
                    "fa401b55b07ee70a54c6dae3903c783a6e65064312529ea57175cb5f8dec6634", "Apache-2.0",
                    R.string.onphone_note_gemma_e2b, CONTEXT),
            new Model("gemma-4-e2b-buddy", "Gemma 4 E2B Buddy", "ghorbelhamdi/gemma-4-E2B-buddy-GGUF",
                    "6237eb0d49ab9569a09357b4e709ae4ca2ed7aac", "gemma-4-E2B-buddy-Q6_K.gguf", 3829835456L,
                    "fde0fabf9b595f32952dc02e6a2906a192e7c7e4e64e1e5ff0a4dc07ab5e146b", "Apache-2.0",
                    R.string.onphone_note_gemma_e2b_buddy, CONTEXT),
            new Model("gemma-4-e4b", "Gemma 4 E4B", "google/gemma-4-E4B-it-qat-q4_0-gguf",
                    "4b4a2c1d584be7264f87aac328a1bc739ce81b6c", "gemma-4-E4B_q4_0-it.gguf", 5154941280L,
                    "676c35070db6dbe52f93e9c864ee0fba4eddea94b9c875d9cb10daff453fbaee", "Apache-2.0",
                    R.string.onphone_note_gemma_e4b, CONTEXT),
            new Model("qwen3.5-2b", "Qwen3.5 2B", "unsloth/Qwen3.5-2B-GGUF",
                    "f6d5376be1edb4d416d56da11e5397a961aca8ae", "Qwen3.5-2B-Q4_0.gguf", 1214873856L,
                    "cd70221bebaee0503e0f6717e174250cd7825aa88438b3aabec9ad55731d9bb1", "Apache-2.0",
                    R.string.onphone_note_qwen_2b, CONTEXT),
            new Model("qwen3.5-4b", "Qwen3.5 4B", "unsloth/Qwen3.5-4B-GGUF",
                    "e87f176479d0855a907a41277aca2f8ee7a09523", "Qwen3.5-4B-Q4_0.gguf", 2583221408L,
                    "298fcb5fe7a77ccc79745ae24751560c5ac56874caff4bb39b1f2055bd72b8bb", "Apache-2.0",
                    R.string.onphone_note_qwen_4b, 32768), // at 49152 its cache didn't map for the NPU
    };

    /** Where it runs: the user's pick ("auto" takes the first that starts, in this order). */
    static final String[] DEVICES = {"auto", "npu", "gpu", "cpu"};

    private OnPhone() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("onphone", Context.MODE_PRIVATE);
    }

    static Model model(String id) {
        for (Model m : MODELS) if (m.id.equals(id)) return m;
        return null;
    }

    private static File dir(Context c) {
        return new File(Linux.root(c), "root/.buddy/onphone");
    }

    /** The phone's memory as Android reports it (0 if it doesn't say). */
    static long ram(Context c) {
        android.app.ActivityManager am = c.getSystemService(android.app.ActivityManager.class);
        if (am == null) return 0;
        android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        return mi.totalMem;
    }

    /**
     * The model's file is more than half the phone's memory: its weights have to sit there next to Android and the
     * apps that are open, so it may not start. A rule of thumb for the lists, not a measurement: nothing is refused.
     */
    static boolean tight(Context c, Model m) {
        long ram = ram(c);
        return ram > 0 && m.size > ram / 2;
    }

    /**
     * A Snapdragon phone: the build with the Adreno GPU and Hexagon NPU. Others get the plain build (CPU), and so does
     * a Snapdragon phone whose graphics driver is too old for that build (see oldDriver).
     */
    static boolean snapdragon() {
        return snapdragonChip() && !plainOnly();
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
    private static final int SHIM = 1;

    /**
     * The Snapdragon build couldn't even load here: the plain one is used, for as long as nothing changed that could
     * make it load (the engine, the OpenCL stand-in, the phone's system and so its graphics driver).
     */
    static boolean plainOnly() {
        Context c = BuddyApp.context();
        return c != null && plainMark().equals(sp(c).getString("engine_plain_only_for", ""));
    }

    private static String plainMark() {
        return ENGINE + "/" + SHIM + "/" + android.os.Build.VERSION.INCREMENTAL;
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
        return snapdragon() ? SNAPDRAGON_SIZE : PLAIN_SIZE;
    }

    static boolean engineReady(Context c) {
        return new File(dir(c), "engine/bin/llama-server").isFile()
                && ENGINE.equals(sp(c).getString("engine", "")) && snapdragon() == sp(c).getBoolean("engine_snapdragon", false);
    }

    static boolean downloaded(Context c, Model m) {
        return new File(dir(c), "models/" + m.file).isFile();
    }

    static List<Model> downloaded(Context c) {
        List<Model> out = new ArrayList<>();
        for (Model m : MODELS) if (downloaded(c, m)) out.add(m);
        return out;
    }

    /** Bytes of it on the phone so far (a download in progress: its .part file). */
    static long progress(Context c, Model m) {
        File f = new File(dir(c), "models/" + m.file + ".part");
        return f.isFile() ? f.length() : 0;
    }

    static long engineProgress(Context c) {
        File f = new File(dir(c), "tmp/engine.tgz");
        return f.isFile() ? f.length() : 0;
    }

    static String device(Context c) {
        return sp(c).getString("device", "auto");
    }

    static void setDevice(Context c, String d) {
        if (d.equals(device(c))) return; // (the one already picked: a chat's model keeps running)
        sp(c).edit().putString("device", d).apply();
        stopWhenIdle(); // the next request starts it there (an answer under way finishes first)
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

    /** Where it ran last ("npu", "gpu", "cpu"), or "" before its first start. */
    static String ranOn(Context c) {
        return sp(c).getString("ran_on", "");
    }

    // ------------------------------------------------------------------ downloads

    /** Runs onphone-get in Buddy's Linux; null when it went through, else what went wrong. (Parakeet's too.) */
    static String get(Context c, String... args) {
        try {
            Helper.sync(c); // (the script comes with the app's Linux files)
            String[] cmd = new String[args.length + 2];
            cmd[0] = "/bin/bash";
            cmd[1] = "/root/bin/onphone-get";
            System.arraycopy(args, 0, cmd, 2, args.length);
            Process p = Linux.builder(c, cmd).redirectErrorStream(true).start();
            p.getOutputStream().close();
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
     * download from a screen at a time, Parakeet's included (its screen and this one each wait for the other's to end).
     * ENGINE_GET: one fetch of the engine at a time, taken only while it's fetched, so a chat that needs the engine
     * (ensure) waits for that and nothing else, not for a model's or Parakeet's download. Order: DOWNLOADS or
     * ENGINE_LOCK, then ENGINE_GET; nothing else is taken while ENGINE_GET is held.
     */
    static final Object DOWNLOADS = new Object();
    private static final Object ENGINE_LOCK = new Object(), ENGINE_GET = new Object();

    /** Fetches the engine if it's missing or another version; null when it's there. */
    static String getEngine(Context c) {
        synchronized (ENGINE_GET) {
            if (engineReady(c)) return null;
            boolean sd = snapdragon();
            String err = get(c, "engine", ENGINE_URL + (sd ? "-snapdragon" : "") + ".tar.gz", sd ? SNAPDRAGON_SHA : PLAIN_SHA);
            if (err == null) sp(c).edit().putString("engine", ENGINE).putBoolean("engine_snapdragon", sd).apply();
            return err;
        }
    }

    /** What download() returns when the user cancelled it (not a failure to show, and not done either). */
    static final String CANCELLED = "cancelled";

    /**
     * Fetches the engine (if needed) and the model, then lists it as one of the service's; null when done,
     * CANCELLED when the user stopped it (nothing is listed then), else what went wrong.
     */
    static String download(Context c, Model m) {
        String err;
        synchronized (DOWNLOADS) {
            err = cancelled ? CANCELLED : getEngine(c);
            if (err == null && !cancelled && !downloaded(c, m)) err = get(c, "model", m.url, m.sha256, m.file);
            if (err == null && cancelled && !downloaded(c, m)) err = CANCELLED;
        }
        if (err == null) sync(c);
        return err;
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
        final Context app = c.getApplicationContext();
        final boolean engine = !engineReady(c);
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
        if (m.id.equals(running)) stopWhenIdle();
        //noinspection ResultOfMethodCallIgnored
        new File(dir(c), "models/" + m.file).delete();
        //noinspection ResultOfMethodCallIgnored
        new File(dir(c), "models/" + m.file + ".part").delete();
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
                models.put(new JSONObject().put("id", m.id).put("name", m.name).put("window", m.context)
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

    /** Android's own reading: severe and up is where it starts closing apps to cool the phone down. */
    static boolean tooHot(Context c) {
        android.os.PowerManager pm = c.getSystemService(android.os.PowerManager.class);
        return pm != null && pm.getCurrentThermalStatus() >= android.os.PowerManager.THERMAL_STATUS_SEVERE;
    }

    private static boolean watching;

    /** While the engine runs: stopped as soon as the phone gets too hot (a chat then says why on its next step). */
    private static synchronized void watchHeat(Context c) {
        if (watching) return;
        android.os.PowerManager pm = c.getSystemService(android.os.PowerManager.class);
        if (pm == null) return;
        watching = true;
        pm.addThermalStatusListener(c.getMainExecutor(), status -> {
            if (status >= android.os.PowerManager.THERMAL_STATUS_SEVERE && proc != null) stopLater(); // (at once)
        });
    }

    // ------------------------------------------------------------------ the engine

    private static Process proc;
    private static volatile String running = "";
    private static volatile long lastUsed;
    /** Requests going through the relay now: the engine isn't idle while one is answered. */
    private static final java.util.concurrent.atomic.AtomicInteger inFlight = new java.util.concurrent.atomic.AtomicInteger();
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

    private static final ThreadLocal<Boolean> BEGUN = new ThreadLocal<>();

    /** A request the engine answers starts (see ensure); endIfBegun() when its answer is through (see Relay). */
    private static void begin() {
        inFlight.incrementAndGet();
        BEGUN.set(true);
        touch();
    }

    static void endIfBegun() {
        if (!Boolean.TRUE.equals(BEGUN.get())) return;
        BEGUN.remove();
        inFlight.decrementAndGet();
        touch();
    }

    static void stop() {
        synchronized (ENGINE_LOCK) {
            if (proc != null) {
                proc.destroy();
                try {
                    if (!proc.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) proc.destroyForcibly();
                } catch (InterruptedException ignored) {
                }
            }
            proc = null;
            running = "";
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
                if (cmd.contains("llama-server") && cmd.contains("--port " + PORT + " ")) android.os.Process.killProcess(pid);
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
        synchronized (ENGINE_LOCK) {
            String err = ensure0(c, modelId);
            if (err == null) begin();
            return err;
        }
    }

    private static String ensure0(Context c, String modelId) {
        touch();
        watchHeat(c);
        if (tooHot(c)) { // a model works the chip hard: Android closes apps once the phone gets too hot
            stop();
            return c.getString(R.string.onphone_too_hot);
        }
        Model m = model(modelId);
        if (m == null) return "No model \"" + modelId + "\" on this phone.";
        if (!downloaded(c, m)) return m.name + " isn't downloaded. Download it again in Buddy's Settings → Models on this phone.";
        // running with it: used as it is (a health check can be slow while it answers another request)
        if (proc != null && proc.isAlive() && m.id.equals(running)) return null;
        // another model is answering another chat: that answer finishes first (requests waiting for this lock
        // haven't begun, so they don't count)
        if (proc != null && proc.isAlive()) waitIdle(0);
        stop();
        killOrphans();
        if (!engineReady(c)) { // missing, or another version than this Buddy's: fetched now
            String err = getEngine(c);
            if (err != null) return "The engine couldn't be downloaded: " + err;
        }
        if (snapdragon()) shim(c);
        String pick = snapdragon() ? device(c) : "cpu"; // the plain build has the CPU only
        List<String> order = new ArrayList<>();
        if (!"auto".equals(pick)) order.add(pick);
        else {
            String last = ranOn(c); // where it worked last time first
            if (!last.isEmpty()) order.add(last);
            for (String d : new String[]{"npu", "gpu", "cpu"}) if (!order.contains(d)) order.add(d);
        }
        StringBuilder why = new StringBuilder();
        for (String d : order) {
            if (!snapdragon() && !"cpu".equals(d)) continue; // the plain build has the CPU only
            String err = start(c, m, d);
            if (err == null) {
                sp(c).edit().putString("ran_on", d).apply();
                return null;
            }
            why.append(why.length() > 0 ? "\n" : "").append(d.toUpperCase(java.util.Locale.ROOT)).append(": ").append(err);
            // the NPU picked by hand, and the model couldn't be mapped for it (a 6 GB file on a phone's NPU): the
            // engine's own words stay, with what to do under them
            if ("npu".equals(d) && order.size() == 1 && err.contains("fastrpc_mmap")) {
                why.append("\n").append(c.getString(R.string.onphone_npu_too_big, c.getString(R.string.onphone_title),
                        c.getString(R.string.onphone_runs_on), c.getString(R.string.onphone_dev_auto)));
            }
        }
        // the Snapdragon build couldn't load at all on this phone (an old graphics driver): the plain build, on the CPU
        if (snapdragon() && oldDriver(why.toString())) {
            sp(c).edit().putString("engine_plain_only_for", plainMark()).apply();
            String err = getEngine(c); // (engineReady is false now: the plain build is fetched)
            if (err == null) err = start(c, m, "cpu");
            if (err == null) {
                sp(c).edit().putString("ran_on", "cpu").apply();
                return null;
            }
            why.append("\nCPU: ").append(err);
        }
        return "The model didn't start on this phone.\n" + why;
    }

    /**
     * The Snapdragon build's lib folder gets Buddy's stand-in libOpenCL.so (native/clshim.c), found before the phone's
     * own: it hands every call to the phone's driver, and one the driver is too old for gives an error instead of
     * stopping the engine from loading (issue #108: an OpenCL 2.0 driver). Kept up to date with Buddy's.
     */
    private static void shim(Context c) {
        File from = new File(c.getApplicationInfo().nativeLibraryDir, "libbuddyopencl.so");
        File to = new File(dir(c), "engine/lib/libOpenCL.so");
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

    private static String start(Context c, Model m, String device) {
        File engine = new File(dir(c), "engine");
        String dev = "none";
        for (int i = 0; i < DEV.length; i += 2) if (DEV[i].equals(device)) dev = DEV[i + 1];
        List<String> cmd = new ArrayList<>();
        cmd.add("/system/bin/linker64"); // Android runs a downloaded program only through its own loader
        cmd.add(new File(engine, "bin/llama-server").getAbsolutePath());
        String[] args = {"-m", new File(dir(c), "models/" + m.file).getAbsolutePath(), "--host", "127.0.0.1",
                "--port", String.valueOf(PORT), "--jinja", "-c", String.valueOf(m.context), "-np", "1",
                "-dev", dev, "-ngl", "none".equals(dev) ? "0" : "99", "--alias", m.id, "--no-webui",
                // its progress is logged once a batch: 512 tokens (the default 2048 said nothing for minutes on a slow
                // phone's CPU; measured on a Snapdragon 8 Gen 3: the same speed, 121 against 120 tokens a second)
                "-b", "512",
                // small models can think in circles (Qwen3.5 2B spent 7 minutes on a chat's title): capped, and since
                // the engine answers one request at a time, the chat's own request no longer waits behind it
                "--reasoning", think(c) ? "on" : "off",
                "--reasoning-budget", "512", "--reasoning-budget-message", " Enough thinking: answer now."};
        for (String a : args) cmd.add(a);
        // run from its library folder: the plain build (phones without Snapdragon) loads its CPU code from the
        // program's folder or the current one, and through linker64 the program's folder is /system/bin (issue #67:
        // "no backends are loaded" on a Pixel)
        ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true).directory(new File(engine, "lib"));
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
        loading = m.name;
        loadingOn = device;
        loadingSince = android.os.SystemClock.elapsedRealtime();
        try {
            return startAndWait(c, m, pb, log);
        } finally {
            loading = null;
        }
    }

    private static String startAndWait(Context c, Model m, ProcessBuilder pb, File log) {
        try {
            proc = pb.start();
            proc.getOutputStream().close();
        } catch (Exception e) {
            proc = null;
            return String.valueOf(e.getMessage());
        }
        long by = android.os.SystemClock.elapsedRealtime() + 180_000;
        while (android.os.SystemClock.elapsedRealtime() < by) {
            if (!proc.isAlive()) {
                proc = null;
                return tail(log);
            }
            if (healthy() && proc.isAlive()) { // (a 200 from another engine on the port doesn't count)
                running = m.id;
                return null;
            }
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                break;
            }
        }
        stop();
        return "It didn't get ready in 3 minutes.";
    }

    private static boolean healthy() {
        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL("http://127.0.0.1:" + PORT + "/health").openConnection();
            con.setConnectTimeout(1000);
            con.setReadTimeout(2000);
            return con.getResponseCode() == 200;
        } catch (Exception e) {
            return false;
        } finally {
            if (con != null) con.disconnect();
        }
    }

    // ------------------------------------------------------------------ what it's doing (the chat's line, Running now)

    /** The model being started (loaded into memory), on which chip, since when; null when none is. */
    private static volatile String loading, loadingOn;
    private static volatile long loadingSince;

    /**
     * What the engine is doing for the request it's answering, in words for the chat's line and the Running now sheet:
     * loading the model, reading the request (from its log: "prompt processing, n_tokens = 2048, progress = 0.44,
     * t = 13.59 s / 150.65 tokens per second", one line a batch), or writing the answer (reading done, the answer's
     * end not logged yet). Null when it isn't working on one.
     */
    static String workLine(Context c) {
        String name = loading;
        long now = android.os.SystemClock.elapsedRealtime();
        if (name != null) {
            return c.getString(R.string.onphone_work_loading, name, chip(c, loadingOn), Rules.Rule.duration(c, (int) ((now - loadingSince) / 1000)));
        }
        if (proc == null || !proc.isAlive() || inFlight.get() == 0) return null;
        File log = new File(c.getCacheDir(), "onphone.log");
        String tail = tailText(log, 16384);
        int start = tail.lastIndexOf("launch_slot_");
        if (start < 0 || tail.indexOf("release:", start) >= 0) return c.getString(R.string.onphone_work_reading_start);
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "prompt processing, n_tokens = +(\\d+), progress = ([0-9.]+), t = +([0-9.]+) s / ([0-9.]+) tokens per second")
                .matcher(tail.substring(start));
        String done = null, prog = null, rate = null;
        while (m.find()) {
            done = m.group(1);
            prog = m.group(2);
            rate = m.group(4);
        }
        if (done == null) return c.getString(R.string.onphone_work_reading_start);
        int n = Integer.parseInt(done);
        double p = Double.parseDouble(prog), r = Double.parseDouble(rate);
        if (p >= 0.999) { // read: it's writing (its end isn't logged until the answer is done)
            long since = Math.max(0, System.currentTimeMillis() - log.lastModified());
            return c.getString(R.string.onphone_work_writing, Rules.Rule.duration(c, (int) (since / 1000)));
        }
        int total = p > 0 ? (int) Math.round(n / p) : n;
        int left = r > 0 ? (int) Math.round((total - n) / r) : 0;
        java.text.NumberFormat f = java.text.NumberFormat.getIntegerInstance();
        return c.getString(R.string.onphone_work_reading, (int) Math.floor(p * 100), f.format(n), f.format(total),
                Rules.Rule.duration(c, Math.max(1, left)));
    }

    /** The engine is loading a model or answering a request now (not idle between an agent's requests). */
    static boolean busy() {
        return loading != null || inFlight.get() > 0;
    }

    /** When the engine last showed it's moving (its log grew, or a model began loading), as elapsedRealtime; 0: never. */
    static long movedAt(Context c) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (loading != null) return now;
        if (proc == null || !proc.isAlive()) return 0;
        long age = System.currentTimeMillis() - new File(c.getCacheDir(), "onphone.log").lastModified();
        return age < 0 ? now : now - age;
    }

    private static String chip(Context c, String device) {
        return c.getString("npu".equals(device) ? R.string.onphone_dev_npu : "gpu".equals(device) ? R.string.onphone_dev_gpu
                : R.string.onphone_dev_cpu);
    }

    /** The chip the engine runs on now, in words ("the CPU"), or null when it isn't running. */
    static String runningOn(Context c) {
        if (proc == null || !proc.isAlive() || running.isEmpty()) return null;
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

    /** The end of the engine's log: why it stopped. (Parakeet's helper's too.) */
    static String tail(File log) {
        try {
            byte[] b = java.nio.file.Files.readAllBytes(log.toPath());
            String s = new String(b, java.nio.charset.StandardCharsets.UTF_8).trim();
            String[] lines = s.split("\n");
            StringBuilder out = new StringBuilder();
            for (int i = Math.max(0, lines.length - 3); i < lines.length; i++) out.append(lines[i].trim()).append(' ');
            return out.toString().trim();
        } catch (Exception e) {
            return "it stopped";
        }
    }
}
