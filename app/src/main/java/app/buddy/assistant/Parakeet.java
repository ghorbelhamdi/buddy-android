package app.buddy.assistant;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Voice input on this phone (discussion #112): NVIDIA's Parakeet TDT 0.6B v3 speech model, run by sherpa-onnx. Free,
 * and the audio never leaves the phone. Buddy downloads sherpa-onnx's official Android libraries and the model (see
 * linux/onphone-get), and runs them in a helper of its own (native/stt.c, in the APK as libbuddystt.so): a separate
 * process, so its 1.2 GB and a crash stay out of Buddy's. The helper loads the model once, then turns each recording
 * it gets on stdin into text. Recording is MicServer's, as for ChatGPT voice; Buddy's own pause detection
 * (EndOfSpeech) ends it. A long dictation is turned into text in pieces while the user talks (SpeechPieces).
 *
 * The downloads land in Buddy's Linux next to the models on this phone (onphone-get fetches them there). Each file is
 * then copied out of it to a folder only Buddy itself can reach (not in backups), checked against its own SHA-256 on
 * the way: the helper runs outside Linux, so code that an agent in Linux could change mustn't be loaded there, and the
 * model mustn't be one an agent could change either (tokens.txt alone decides what the transcript says).
 *
 * Not in Buddy Code, which downloads no program (Edition.DOWNLOADED_NATIVE): nothing there offers Parakeet, and what
 * would download or start it refuses.
 */
final class Parakeet {
    /** sherpa-onnx's release: native/stt.c is built with its header (third_party/sherpa-onnx), and checks it. */
    static final String SHERPA = "2.0.1";
    static final String NAME = "Parakeet TDT 0.6B v3", LICENSE = "CC BY 4.0";
    private static final String LIB_URL = Edition.DOWNLOADED_NATIVE ? "https://github.com/k2-fsa/sherpa-onnx/releases/download/v"
            + SHERPA + "/sherpa-onnx-v" + SHERPA + "-android.tar.bz2" : "";
    private static final String LIB_SHA = "39003753ec293425ed56723ea9b972b98841a490af3311670c3060548d654330";
    private static final long LIB_SIZE = 45300379L;
    /** The two libraries the helper loads, from that archive: name, SHA-256. */
    private static final String[][] LIBS = {
            {"libsherpa-onnx-c-api.so", "0eadae93c4d595a26584d7eebde7b397b9a36d01eee3ebc7262e0d34df2fce10"},
            {"libonnxruntime.so", "33847ad43bffe204699fd4a27f7f3603452a8cdaf2f9a44983a0bc31ffcf2da1"}};
    private static final String REPO = "csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8",
            REV = "ed5d745623472f97cfc2e6c2916ee248798fc5a8";
    /** The model's files: name, size, SHA-256. */
    private static final String[][] FILES = {
            {"tokens.txt", "93939", "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d"},
            {"decoder.int8.onnx", "11845274", "0222a86147299d4dee90edf95b6d13827edb42ad8b7c9cf0b2582f030937c0b5"},
            {"joiner.int8.onnx", "6355277", "cbd02f3696e9944970111fb439d9c3fd365a80374565f13f2b9c7007d253fc98"},
            {"encoder.int8.onnx", "652282294", "1afbe69c1ffdabee94755f42e4daf1d93549131a3da11356bda84fcef0f2c479"}};
    /** Parakeet v3's languages. Of Buddy's (SpokenLanguages) it has the European ones, without Turkish. */
    private static final java.util.Set<String> SUPPORTED = new java.util.HashSet<>(java.util.Arrays.asList(
            "bg", "hr", "cs", "da", "nl", "en", "et", "fi", "fr", "de", "el", "hu", "it", "lv", "lt", "mt", "pl", "pt",
            "ro", "sk", "sl", "es", "sv", "ru", "uk"));
    /** 2 and 4 were as fast as each other on a OnePlus 12, 6 slower. */
    private static final int THREADS = 4;
    /** Unloaded this long after its last use: it holds about 1.2 GB. */
    private static final long IDLE_MS = 5 * 60_000;
    /** Read from the microphone at a time: 120 ms, three of MicServer's chunks. */
    private static final int PULL = 3840;

    private static final Handler main = new Handler(Looper.getMainLooper());

    private Parakeet() {
    }

    static boolean supports(String bcp47) {
        return SUPPORTED.contains(bcp47.split("-")[0].toLowerCase(java.util.Locale.ROOT));
    }

    // ------------------------------------------------------------------ files

    /** Where the downloads land, in Buddy's Linux (with the models on this phone). */
    private static File dir(Context c) {
        try {
            LinuxPath.file(Linux.root(c), OnPhone.DIR + "/stt/model"); // (nor is a folder in it a link)
            LinuxPath.file(Linux.root(c), OnPhone.DIR + "/stt/tmp");
            return LinuxPath.file(Linux.root(c), OnPhone.DIR + "/stt");
        } catch (java.io.IOException e) { // (a link: what it leads to is no download of ours)
            return new File(c.getNoBackupFilesDir(), "no-stt");
        }
    }

    /** The model the helper loads, out of Linux's reach (and out of Android's backups). */
    private static File modelDir(Context c) {
        return new File(c.getNoBackupFilesDir(), "parakeet/model");
    }

    /** The libraries, out of Linux's reach (and out of Android's backups). */
    private static File libDir(Context c) {
        return new File(c.getNoBackupFilesDir(), "parakeet/lib");
    }

    private static boolean libsReady(Context c) {
        File d = libDir(c);
        for (String[] l : LIBS) if (!new File(d, l[0]).isFile()) return false;
        return SHERPA.equals(readSmall(new File(d, "VERSION")));
    }

    /** Everything is on the phone (the libraries of this Buddy's sherpa-onnx, and the model). */
    static boolean downloaded(Context c) {
        if (!libsReady(c)) return false;
        for (String[] f : FILES) if (!new File(modelDir(c), f[0]).isFile()) return false;
        return true;
    }

    static long size() {
        long n = LIB_SIZE;
        for (String[] f : FILES) n += Long.parseLong(f[1]);
        return n;
    }

    /** Bytes downloaded so far, of size(). */
    static long progress(Context c) {
        long n = libsReady(c) ? LIB_SIZE : new File(dir(c), "tmp/sherpa.tar.bz2").length();
        for (String[] f : FILES) {
            File taken = new File(modelDir(c), f[0]), done = new File(dir(c), "model/" + f[0]);
            n += taken.isFile() ? taken.length() : done.isFile() ? done.length() : new File(dir(c), "model/" + f[0] + ".part").length();
        }
        return n;
    }

    /** Room the download needs on top of what it fetches: each file is copied out of Linux, the largest one left 652 MB. */
    static long copyRoom(Context c) {
        long n = 0;
        for (String[] f : FILES) if (!new File(modelDir(c), f[0]).isFile()) n = Math.max(n, Long.parseLong(f[1]));
        return n;
    }

    private static String readSmall(File f) {
        try {
            byte[] b = java.nio.file.Files.readAllBytes(f.toPath());
            return new String(b, StandardCharsets.UTF_8).trim();
        } catch (Exception e) {
            return "";
        }
    }

    // ------------------------------------------------------------------ download and remove

    /** The download in progress, and how the last one ended; they outlive the screen. */
    static volatile boolean busy, cancelled;
    static volatile String failed;

    /**
     * Fetches what's missing: null when it's all there, else what went wrong (the script's own words). One download on
     * the phone at a time: it waits for the models on this phone's (OnPhone's lock).
     */
    static String download(Context c) {
        if (!Edition.DOWNLOADED_NATIVE) return "Parakeet isn't in Buddy Code.";
        synchronized (OnPhone.DOWNLOADS) {
            if (cancelled) return null;
            if (!libsReady(c)) {
                String err = OnPhone.get(c, "stt-lib", LIB_URL, LIB_SHA, SHERPA);
                if (err == null) err = takeLibs(c);
                if (err != null) return err;
            }
            for (String[] f : FILES) {
                if (cancelled) return null;
                if (new File(modelDir(c), f[0]).isFile()) continue;
                // one already in Linux (from a download that stopped before its copy, or put there by someone else)
                // is copied out if it's the right one; else it's gone, and fetched once
                File got = new File(dir(c), "model/" + f[0]);
                if (got.isFile()) {
                    String err = takeModel(c, f);
                    if (err == null) continue;
                    if (cancelled) return null;
                    if (got.isFile()) return err; // (it was the right one, but its copy stopped: no room, say)
                }
                String err = OnPhone.getModel(c, () -> cancelled, "stt-model",
                        "https://huggingface.co/" + REPO + "/resolve/" + REV + "/" + f[0], f[2], f[0]);
                if (err == null) err = takeModel(c, f);
                if (cancelled) return null;
                if (err != null) return err;
            }
            return null;
        }
    }

    /**
     * Copies a model file out of Linux, checking the bytes it writes against the file's own size and SHA-256 (what's
     * in Linux could change meanwhile), then removes it from Linux. Null when it's in place. A file that doesn't match
     * is deleted; one whose copy stopped (Cancel, no room) stays, for the next try.
     */
    private static String takeModel(Context c, String[] f) {
        File from = new File(dir(c), "model/" + f[0]), to = new File(modelDir(c), f[0]), fresh = new File(modelDir(c), f[0] + ".new");
        long size = Long.parseLong(f[1]), n = 0;
        try {
            modelDir(c).mkdirs();
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            try (InputStream in = new FileInputStream(from); OutputStream out = new FileOutputStream(fresh)) {
                byte[] b = new byte[65536];
                int got;
                while (n <= size && (got = in.read(b)) > 0) { // (never more than one byte past its size)
                    if (cancelled) return "";
                    got = (int) Math.min(got, size + 1 - n);
                    md.update(b, 0, got);
                    out.write(b, 0, got);
                    n += got;
                }
            }
            StringBuilder hex = new StringBuilder();
            for (byte x : md.digest()) hex.append(String.format("%02x", x));
            if (n != size || !hex.toString().equals(f[2])) {
                //noinspection ResultOfMethodCallIgnored
                from.delete();
                return c.getString(R.string.parakeet_model_mismatch);
            }
            if (!fresh.renameTo(to)) return c.getString(R.string.parakeet_model_mismatch);
            //noinspection ResultOfMethodCallIgnored
            from.delete();
            return null;
        } catch (Exception e) {
            return String.valueOf(e.getMessage());
        } finally {
            //noinspection ResultOfMethodCallIgnored
            fresh.delete();
        }
    }

    /**
     * Moves the libraries the script unpacked out of Linux, each checked against its own SHA-256 on the way (an agent
     * may have changed them since the archive's check), then takes them out of Linux.
     */
    private static String takeLibs(Context c) {
        File from = new File(dir(c), "lib");
        if (Linux.isLink(from)) return c.getString(R.string.parakeet_lib_mismatch);
        File to = libDir(c), fresh = new File(to.getParentFile(), "lib.new");
        Linux.deleteTree(fresh);
        fresh.mkdirs();
        try {
            if (!SHERPA.equals(readSmall(new File(from, "VERSION")))) return c.getString(R.string.parakeet_lib_mismatch);
            for (String[] l : LIBS) {
                java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
                try (InputStream in = new FileInputStream(new File(from, l[0]));
                     OutputStream out = new FileOutputStream(new File(fresh, l[0]))) {
                    byte[] b = new byte[65536];
                    int n;
                    while ((n = in.read(b)) > 0) {
                        md.update(b, 0, n);
                        out.write(b, 0, n);
                    }
                }
                StringBuilder hex = new StringBuilder();
                for (byte x : md.digest()) hex.append(String.format("%02x", x));
                if (!hex.toString().equals(l[1])) return c.getString(R.string.parakeet_lib_mismatch);
            }
            try (OutputStream out = new FileOutputStream(new File(fresh, "VERSION"))) {
                out.write((SHERPA + "\n").getBytes(StandardCharsets.UTF_8));
            }
            Linux.deleteTree(to);
            if (!fresh.renameTo(to)) return c.getString(R.string.parakeet_lib_mismatch);
            return null;
        } catch (Exception e) {
            return String.valueOf(e.getMessage());
        } finally {
            Linux.deleteTree(fresh);
            Linux.deleteTree(from);
        }
    }

    /**
     * Stops the download (in the background: it waits on Buddy's Linux). Only Parakeet's: its curl is found by where it
     * writes, so a download of the models on this phone goes on.
     */
    static void cancelDownload(Context c) {
        cancelled = true;
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            try { // curl first, then the script; the [x] keeps each pattern from matching this command's own shell
                Linux.exec(app, "pkill -f '[c]url -sSfL --retry 3 .*/onphone/stt/' ; pkill -f '[o]nphone-get stt-'", 10);
            } catch (Exception ignored) {
            }
        }, "parakeet-cancel").start();
    }

    /**
     * Remove: the helper stops, the model and the libraries go (both places), and voice input goes back to the phone's
     * (its sheet says so).
     */
    static void delete(Context c, Runnable done) {
        final Context app = c.getApplicationContext();
        if (active()) cancel(); // (on the main thread: it tells the listener)
        new Thread(() -> {
            synchronized (HELPER) { // (a listen still finishing can't start the helper again on half-deleted files)
                stop();
                Linux.deleteTree(dir(app));
                Linux.deleteTree(libDir(app).getParentFile());
            }
            if ("parakeet".equals(Prefs.voiceEngine(app))) Prefs.setVoiceEngine(app, "phone");
            failed = null;
            main.post(done);
        }, "parakeet-delete").start();
    }

    // ------------------------------------------------------------------ the helper

    /** Its pipe is used by one recording at a time: ensure, transcribe and stop hold this. */
    private static final Object HELPER = new Object();
    private static Process proc;
    private static DataOutputStream toHelper;
    private static BufferedReader fromHelper;
    /** The model is loaded (read without the lock, from the main thread). */
    private static volatile boolean ready, preparing;
    private static volatile long lastUsed;

    private static File log(Context c) {
        return new File(c.getCacheDir(), "parakeet.log");
    }

    /** The helper running with the model loaded: null when it is, else why not (its own words). Off the main thread. */
    static String ensure(Context c) {
        if (!Edition.DOWNLOADED_NATIVE) return download(c); // (why not)
        synchronized (HELPER) {
            if (proc != null && proc.isAlive() && ready) return null;
            stop0();
            if (!downloaded(c)) return c.getString(R.string.parakeet_not_downloaded);
            File log = log(c);
            String[] cmd = {c.getApplicationInfo().nativeLibraryDir + "/libbuddystt.so", modelDir(c).getAbsolutePath(),
                    String.valueOf(THREADS), SHERPA};
            ProcessBuilder pb = new ProcessBuilder(cmd).redirectError(log); // (a fresh log each start)
            // sherpa-onnx's libraries, and the system's for what they need (liblog, libandroid)
            pb.environment().put("LD_LIBRARY_PATH", libDir(c).getAbsolutePath() + ":/system/lib64");
            final Process p;
            try {
                p = pb.start();
            } catch (Exception e) {
                return c.getString(R.string.parakeet_start_failed, String.valueOf(e.getMessage()));
            }
            final BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
            java.util.concurrent.FutureTask<String> first = new java.util.concurrent.FutureTask<>(in::readLine);
            new Thread(first, "parakeet-start").start();
            String line;
            try {
                line = first.get(60, java.util.concurrent.TimeUnit.SECONDS);
            } catch (java.util.concurrent.TimeoutException e) {
                p.destroyForcibly();
                return c.getString(R.string.parakeet_start_failed, c.getString(R.string.parakeet_not_ready));
            } catch (Exception e) {
                line = null;
            }
            if (line == null || !line.startsWith("READY")) {
                String why = line != null && line.startsWith("ERROR ") ? line.substring(6) : line == null ? "" : line;
                String tail = OnPhone.tail(log);
                p.destroy();
                why = (why + " " + tail).trim();
                if (why.isEmpty()) why = "exit " + exitCode(p);
                return c.getString(R.string.parakeet_start_failed, why);
            }
            proc = p;
            toHelper = new DataOutputStream(new BufferedOutputStream(p.getOutputStream(), 65536));
            fromHelper = in;
            ready = true;
            return null;
        }
    }

    private static int exitCode(Process p) {
        try {
            if (p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) return p.exitValue();
        } catch (InterruptedException ignored) {
        }
        return -1;
    }

    /** What the helper heard in this recording (16 kHz 16-bit mono); throws with the reason when it stopped. */
    private static String transcribe(Context c, byte[] pcm) throws Failed {
        synchronized (HELPER) {
            if (proc == null) { // (stopped meanwhile by Buddy: the engine was changed in Settings)
                String err = ensure(c);
                if (err != null) throw new Failed(err);
            }
            String line;
            try {
                toHelper.writeInt(pcm.length);
                toHelper.write(pcm);
                toHelper.flush();
                line = fromHelper.readLine();
            } catch (java.io.IOException e) { // (a broken pipe: it ended)
                line = null;
            }
            if (line != null && line.startsWith("TEXT ")) return line.substring(5).trim();
            Process p = proc;
            String why = line != null && line.startsWith("ERROR ") ? line.substring(6) : line == null ? "" : line;
            int code = exitCode(p);
            String tail = OnPhone.tail(log(c));
            stop0();
            why = (why + " " + tail).trim();
            throw new Failed(c.getString(R.string.parakeet_stopped, why.isEmpty() ? "exit " + code : why));
        }
    }

    static final class Failed extends Exception {
        Failed(String message) {
            super(message);
        }
    }

    /** The helper ends (stdin closed is its sign), and the model's memory is free again. */
    static void stop() {
        synchronized (HELPER) {
            stop0();
        }
    }

    private static void stop0() {
        ready = false;
        Process p = proc;
        proc = null;
        if (toHelper != null) {
            try {
                toHelper.close();
            } catch (Exception ignored) {
            }
        }
        toHelper = null;
        fromHelper = null;
        if (p == null) return;
        try {
            if (!p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) p.destroyForcibly();
        } catch (InterruptedException e) {
            p.destroyForcibly();
        }
    }

    /** stop(), off the caller's thread. */
    static void stopLater() {
        new Thread(Parakeet::stop, "parakeet-stop").start();
    }

    private static final Runnable idleStop = () -> {
        if (Parakeet.listener == null && android.os.SystemClock.elapsedRealtime() - lastUsed >= IDLE_MS) stopLater();
    };

    /** The idle stop counts from now. Main thread. */
    private static void touch() {
        lastUsed = android.os.SystemClock.elapsedRealtime();
        main.removeCallbacks(idleStop);
        main.postDelayed(idleStop, IDLE_MS + 1000);
    }

    /** Load the model ahead of time (a chat or the bubble opened), so the first tap on the mic is quick. */
    static void prepare(Context c) {
        if (!Edition.DOWNLOADED_NATIVE) return;
        if (ready || preparing || !downloaded(c)) {
            if (ready) touch();
            return;
        }
        preparing = true;
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            try {
                ensure(app); // (an error shows when the user taps the mic)
            } finally {
                preparing = false;
                main.post(Parakeet::touch);
            }
        }, "parakeet-prep").start();
    }

    // ------------------------------------------------------------------ listening

    /** The recording now; the worker threads read it. */
    private static volatile Voice.Listener listener;
    private static volatile boolean finishing;
    /** Held while a worker checks it's still the current recording and reads the microphone. */
    private static final Object PULLING = new Object();

    static boolean active() {
        return listener != null;
    }

    /** Start listening; the model loads meanwhile if it isn't yet (nothing said is lost). Main thread. */
    static String listen(Context c, Voice.Listener l) {
        if (!Edition.DOWNLOADED_NATIVE) return download(c); // (why not)
        final Context app = c.getApplicationContext();
        if (!downloaded(app)) return app.getString(R.string.parakeet_not_downloaded);
        final SpeechPieces pieces = new SpeechPieces();
        synchronized (PULLING) {
            listener = l;
        }
        finishing = false;
        l.onPartial("");
        final EndOfSpeech eos = new EndOfSpeech(Voice.pauseMs());
        MicServer.levels = v -> {
            pieces.level(v); // (here, on the capture thread: it comes with its chunk)
            main.post(() -> {
                if (listener != l || finishing) return;
                l.onLevel(v);
                if (eos.feed(v) && !Voice.overPauses()) finish(); // the user paused: send
            });
        };
        if (!MicServer.startCapture(app)) {
            listener = null;
            MicServer.levels = null;
            return app.getString(R.string.dictation_mic_failed);
        }
        // recording, with the waveform moving, even while the model loads: a status would stop it
        l.onStatus(null);
        new Thread(() -> work(app, l, pieces), "parakeet-listen").start();
        return null;
    }

    private static void work(Context app, Voice.Listener l, SpeechPieces pieces) {
        String err = ensure(app);
        if (err != null) {
            main.post(() -> end(l, err));
            return;
        }
        List<String> said = new ArrayList<>();
        try {
            int empty = 0;
            while (true) {
                byte[] b;
                synchronized (PULLING) {
                    if (listener != l) return; // cancelled: nothing is sent
                    b = MicServer.pull(PULL);
                }
                if (b.length > 0) {
                    empty = 0;
                    pieces.add(b);
                    byte[] piece = pieces.next();
                    if (piece != null) {
                        add(said, transcribe(app, piece));
                        final String sofar = android.text.TextUtils.join(" ", said);
                        main.post(() -> { // The words so far, as each piece is done
                            if (listener == l && !sofar.isEmpty()) l.onPartial(sofar);
                        });
                    }
                    continue;
                }
                // the microphone stopped (the user finished): a last chunk may still be on its way
                if (!MicServer.recording() && ++empty > 3) break;
                Thread.sleep(40);
            }
            if (listener != l) return;
            byte[] rest = pieces.rest();
            // A little silence after the last word: without it, the model often drops it
            if (rest != null) add(said, transcribe(app, java.util.Arrays.copyOf(rest, rest.length + SpeechPieces.SECOND * 6 / 10)));
            final String text = android.text.TextUtils.join(" ", said);
            main.post(() -> {
                if (listener != l) return; // cancelled while the last piece was turned into text
                listener = null;
                finishing = false;
                MicServer.levels = null;
                MicServer.endCapture();
                touch();
                if (text.isEmpty()) l.onEnd(app.getString(R.string.dictation_no_speech));
                else l.onFinal(text);
            });
        } catch (Failed e) {
            main.post(() -> end(l, e.getMessage()));
        } catch (InterruptedException e) {
            main.post(() -> end(l, null));
        }
    }

    private static void add(List<String> said, String text) {
        if (!text.isEmpty()) said.add(text);
    }

    /** The user is done: the microphone stops, and what's left is turned into text. Main thread. */
    static void finish() {
        Voice.Listener l = listener;
        if (l == null || finishing) return;
        finishing = true;
        // A quarter of a second more: Pause is often tapped on the last syllable
        final MicServer.Capture k = MicServer.current();
        main.postDelayed(() -> {
            if (k != null) k.stop();
        }, 250);
        l.onStatus(BuddyApp.str(R.string.dictation_transcribing));
    }

    /** Stop without a result. A piece being turned into text finishes in the helper, and is dropped. Main thread. */
    static void cancel() {
        Voice.Listener l;
        synchronized (PULLING) {
            l = listener;
            listener = null;
        }
        finishing = false;
        MicServer.levels = null;
        MicServer.endCapture();
        if (l != null) {
            touch();
            l.onEnd(null);
        }
    }

    private static void end(Voice.Listener l, String message) {
        if (listener != l) return; // (cancelled: it was told already)
        listener = null;
        finishing = false;
        MicServer.levels = null;
        MicServer.endCapture();
        touch();
        l.onEnd(message);
    }
}
