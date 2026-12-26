package app.buddy.assistant;

import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * The phone's microphone for programs in Buddy's Linux (Claude Code's /voice, Codex's dictation): raw 16-bit
 * mono PCM over a socket in Buddy's Linux folder, which a stand-in `arecord` (linux/arecord) connects to. It is no
 * port: another app could take one first and be the microphone. It only runs while the Terminal is on screen or a
 * dictation goes on, so nothing in Linux can listen in the background.
 */
final class MicServer {
    private static final String FOLDER = "root/.buddy", SOCKET = FOLDER + "/mic.sock";

    /** The socket recorders connect to. */
    private static final class Door {
        private final LocalSocket bound = new LocalSocket(); // (kept: its end closes the socket)
        private final LocalServerSocket in;

        Door(File root) throws IOException {
            LinuxPath.folder(root, FOLDER);
            LinuxPath.delete(root, FOLDER + "/mic-token"); // (of the port there was before)
            if (!LinuxPath.delete(root, SOCKET)) throw new IOException("/" + SOCKET + " is in the way");
            try {
                bound.bind(new LocalSocketAddress(LinuxPath.file(root, SOCKET).getPath(), LocalSocketAddress.Namespace.FILESYSTEM));
                in = new LocalServerSocket(bound.getFileDescriptor());
            } catch (IOException e) {
                close();
                throw e;
            }
        }

        LocalSocket accept() throws IOException {
            return in.accept();
        }

        void close() {
            try {
                Os.shutdown(bound.getFileDescriptor(), OsConstants.SHUT_RDWR); // (closing alone leaves accept waiting)
            } catch (ErrnoException | RuntimeException ignored) { // (closed already)
            }
            try {
                bound.close();
            } catch (IOException ignored) {
            }
        }
    }

    interface Host {
        /** The microphone permission is missing: ask for it on screen. */
        void needMicPermission();

        void onListening(boolean on);
    }

    /** Loudness of what's being recorded (0..1), for a waveform. Called on a background thread. */
    interface Levels {
        void onLevel(float level);
    }

    static volatile Levels levels;

    // Dictation capture: recording starts the moment the user taps the mic, before the program's recorder
    // connects, so the first words aren't lost. A recorder that connects meanwhile gets everything from the tap.
    // Each recording has its own Capture, so one waiting in Claude's queue never mixes with the
    // one before it (still being sent while it's written).
    static final class Capture {
        final java.util.ArrayList<byte[]> chunks = new java.util.ArrayList<>();
        volatile boolean on = true, recording = true;
        /** A recorder has received everything captured, after the capture stopped. */
        volatile boolean drained;
        /** Since when a write to the phone's recognizer has been waiting (0: none): it isn't reading Buddy's audio. */
        volatile long writing;
        /** Its own loudness listener (null: {@link MicServer#levels}). */
        volatile Levels levels;
        int pullChunk, pullOff;
        /** How many of its pieces the phone's recognizer has taken (see pump). */
        volatile int taken;

        /**
         * A piece of the sound that comes from a watch (WatchSpeech), which this capture was made for: from here on it is
         * as one the microphone gave.
         */
        void put(byte[] chunk) {
            synchronized (chunks) {
                if (!on || !recording) return;
                chunks.add(chunk);
                chunks.notifyAll();
            }
            Levels own = levels, lvl = own != null ? own : MicServer.levels;
            if (lvl != null) lvl.onLevel(loudness(chunk, chunk.length));
        }

        /** None (the microphone wasn't available): a recorder records live, as without a capture. */
        static Capture none() {
            Capture k = new Capture();
            k.on = k.recording = false;
            return k;
        }

        /** The user finished talking: stop the microphone; recorders still get what was captured. */
        void stop() {
            recording = false;
        }

        /** Over: forget its audio (its recorder stops getting it). */
        void end() {
            recording = false;
            on = false;
            levels = null;
            synchronized (chunks) {
                chunks.clear();
                pullChunk = pullOff = 0;
                chunks.notifyAll();
            }
            if (feed == this) feed = null;
        }
    }

    /** The latest capture (what the static calls below act on). */
    private static volatile Capture cur;

    static Capture current() {
        return cur;
    }
    /** The capture a recorder connecting now gets (Claude's queue); null: the latest. */
    static volatile Capture feed;
    /**
     * What the next capture() gives instead of the microphone: a watch's sound (Voice.listenTo sets it for the engine it
     * starts right then). Main thread.
     */
    static Capture given;
    /**
     * An engine is warmed up for a watch: a recorder that only tries the microphone (Claude Code does when its voice mode
     * goes on) gets silence, as nobody is at the phone. Off again once the phone's own microphone is wanted.
     */
    static volatile boolean quiet;
    private static Door server;
    /** Between start and stop, also while a socket that failed is opened again: what is being recorded goes on. */
    private static volatile boolean wanted;
    private static Host host;
    /** Which start the server belongs to. */
    private static int turn;
    private static volatile int active;

    private MicServer() {
    }

    /**
     * Start accepting (Terminal visible, or a dictation, which has no host and leaves the Terminal's as it is).
     * An exception when it can't: nothing in Linux would hear the user then.
     */
    static synchronized void start(Context c, Host h) throws IOException {
        if (h != null) {
            host = h;
            quiet = false; // (the Terminal: its programs record the user)
        }
        // (wanted without a server: again() is opening it anew)
        if (server != null || wanted) return;
        server = new Door(Linux.root(c));
        wanted = true;
        final Door s = server;
        final int mine = ++turn;
        final Context app = c.getApplicationContext();
        Thread t = new Thread(() -> {
            for (Door now = s; now != null; now = again(app, now, mine)) {
                try {
                    while (true) {
                        LocalSocket sock = now.accept();
                        new Thread(() -> serve(app, sock), "mic-client").start();
                    }
                } catch (IOException ignored) { // (closed by stop, or it failed: see again)
                }
            }
        }, "mic-server");
        t.setDaemon(true);
        t.start();
    }

    /**
     * The socket failed: it stayed as the server and no later start opened one, so nothing in Linux got the microphone
     * any more. A new one, or null when none is wanted.
     */
    private static Door again(Context c, Door failed, int mine) {
        synchronized (MicServer.class) {
            if (server == failed) server = null;
        }
        failed.close();
        while (true) {
            synchronized (MicServer.class) {
                if (!MicRules.opensAgain(wanted, server != null, mine, turn)) return null;
            }
            try {
                Thread.sleep(MicRules.REOPEN_MS);
            } catch (InterruptedException e) {
                return null;
            }
            synchronized (MicServer.class) {
                if (!MicRules.opensAgain(wanted, server != null, mine, turn)) return null;
                try {
                    return server = new Door(Linux.root(c));
                } catch (IOException ignored) { // (the next try in 2 s)
                }
            }
        }
    }

    /** Stop accepting and end any recording (Terminal left the screen). */
    static synchronized void stop() {
        host = null;
        wanted = false;
        if (server != null) {
            server.close();
            LinuxPath.delete(Linux.root(BuddyApp.context()), SOCKET); // (a recorder then says that the microphone is off)
            server = null;
        }
    }

    /** A dictation is over: the server goes, unless the Terminal is on screen, whose programs use it. */
    static synchronized void release() {
        if (host == null) stop();
    }

    /** The Terminal is on screen, and its programs may use the microphone. */
    static synchronized boolean hosted() {
        return host != null;
    }

    /** Start recording now (the user tapped the mic). False if the microphone isn't available. */
    static boolean startCapture(Context c) {
        endCapture();
        return capture(c, null) != null;
    }

    /**
     * Start a new capture, leaving the ones before it as they are (Claude's queue ends each
     * itself); its loudness goes to lv. Null if the microphone isn't available.
     */
    static Capture capture(Context c, Levels lv) {
        if (given != null) {
            Capture g = given;
            given = null;
            g.levels = lv;
            cur = g;
            return g;
        }
        if (c.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return null;
        int rate = 16000, ch = AudioFormat.CHANNEL_IN_MONO;
        int min = AudioRecord.getMinBufferSize(rate, ch, AudioFormat.ENCODING_PCM_16BIT);
        final AudioRecord r;
        try {
            r = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, ch, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, rate));
            if (r.getState() != AudioRecord.STATE_INITIALIZED) {
                r.release();
                return null;
            }
            r.startRecording();
        } catch (Exception e) {
            return null;
        }
        final Capture k = new Capture();
        k.levels = lv;
        cur = k;
        Thread t = new Thread(() -> {
            byte[] buf = new byte[1280]; // 40 ms
            long kept = 0;
            while (k.recording) {
                int n = r.read(buf, 0, buf.length);
                if (n < 0) break;
                if (n == 0) continue;
                // all of it is kept (recorders and Redo replay it from the start): at most this much, then it stops
                if ((kept += n) > MicRules.CAPTURE_MAX_BYTES) break;
                byte[] chunk = java.util.Arrays.copyOf(buf, n);
                synchronized (k.chunks) {
                    if (!k.on) break;
                    k.chunks.add(chunk);
                    k.chunks.notifyAll();
                }
                Levels own = k.levels, lvl = own != null ? own : levels;
                if (lvl != null) lvl.onLevel(loudness(chunk, n));
            }
            k.recording = false;
            try {
                r.stop();
            } catch (Exception ignored) {
            }
            r.release();
            synchronized (k.chunks) {
                k.chunks.notifyAll();
            }
        }, "mic-capture");
        t.start();
        return k;
    }

    /** For a reader in Buddy itself (ChatGPT voice): the next captured audio, at most max bytes, from the start. */
    static byte[] pull(int max) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(max);
        Capture k = cur;
        if (k == null) return out.toByteArray();
        synchronized (k.chunks) {
            while (out.size() < max && k.pullChunk < k.chunks.size()) {
                byte[] c = k.chunks.get(k.pullChunk);
                int n = Math.min(c.length - k.pullOff, max - out.size());
                out.write(c, k.pullOff, n);
                k.pullOff += n;
                if (k.pullOff == c.length) {
                    k.pullChunk++;
                    k.pullOff = 0;
                }
            }
        }
        return out.toByteArray();
    }

    static boolean recording() {
        Capture k = cur;
        return k != null && k.recording;
    }

    /** The user finished talking: stop the microphone; recorders still get what was captured. */
    static void stopCapture() {
        Capture k = cur;
        if (k != null) k.stop();
    }

    /** Dictation over: forget the captured audio. */
    static void endCapture() {
        Capture k = cur;
        if (k != null) k.end();
    }

    /**
     * The phone's recognizer fed from a capture (Android 13+): everything from the tap, then live,
     * and the end of the stream once the capture has stopped and all of it is written (the recognizer then finishes).
     */
    static void pump(Capture k, OutputStream out) {
        int i = 0;
        try (OutputStream o = out) {
            while (k.on) {
                byte[] next = null;
                boolean live;
                synchronized (k.chunks) {
                    if (i < k.chunks.size()) next = k.chunks.get(i++);
                    live = k.recording;
                    if (next == null && live) {
                        k.chunks.wait(200);
                        continue;
                    }
                }
                if (next == null) break; // (stopped, all written)
                k.writing = android.os.SystemClock.uptimeMillis();
                o.write(next);
                k.writing = 0;
                k.taken = i;
            }
            // a little silence after the last word, at its pace, so the recognizer gets to show it before the end
            byte[] quiet = new byte[1280];
            for (int n = 0; n < 20 && k.on; n++) {
                k.writing = android.os.SystemClock.uptimeMillis();
                o.write(quiet);
                k.writing = 0;
                Thread.sleep(40);
            }
        } catch (Exception ignored) {
        }
    }

    /** Captured audio from the start, then live; silence once it's all sent (the recorder decides when to stop). */
    private static void streamCapture(Capture k, OutputStream out) throws IOException, InterruptedException {
        int i = 0;
        byte[] silence = new byte[1280];
        while (wanted && k.on) {
            byte[] next = null;
            boolean live;
            synchronized (k.chunks) {
                if (i < k.chunks.size()) next = k.chunks.get(i++);
                live = k.recording;
                if (next == null && live) {
                    k.chunks.wait(200);
                    continue;
                }
            }
            if (next != null) {
                out.write(next);
            } else {
                k.drained = true;
                out.write(silence);
                Thread.sleep(40);
            }
        }
    }

    private static void serve(Context c, LocalSocket sock) {
        AudioRecord rec = null;
        try (LocalSocket s = sock) {
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
            String first = in.readLine(); // "<rate> <channels>"
            if (first == null) return;
            String[] p = first.trim().split("\\s+");
            int rate = Integer.parseInt(p[0]);
            int channels = p.length > 1 && "2".equals(p[1]) ? 2 : 1;
            Capture k = feed != null ? feed : cur;
            boolean captured = k != null && k.on && rate == 16000 && channels == 1;
            // (a watch's sound needs no permission for this phone's microphone, and never falls back to it)
            boolean watch = Voice.remote || quiet && host == null;
            if (!watch && c.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                Host h = host;
                if (h != null) h.needMicPermission();
                return;
            }
            if (captured) {
                streamCapture(k, s.getOutputStream());
                return;
            }
            if (watch) {
                byte[] silence = new byte[1280 * channels];
                while (wanted && (Voice.remote || quiet && host == null)) {
                    s.getOutputStream().write(silence); // (throws once the program stops reading)
                    Thread.sleep(40);
                }
                return;
            }
            int chMask = channels == 2 ? AudioFormat.CHANNEL_IN_STEREO : AudioFormat.CHANNEL_IN_MONO;
            int min = AudioRecord.getMinBufferSize(rate, chMask, AudioFormat.ENCODING_PCM_16BIT);
            rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, chMask,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(min, rate)); // ~0.5 s of buffer
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) return;
            rec.startRecording();
            listening(+1);
            OutputStream out = s.getOutputStream();
            byte[] buf = new byte[Math.max(min, 3200)];
            while (wanted) {
                int n = rec.read(buf, 0, buf.length);
                if (n < 0) break;
                if (n > 0) {
                    out.write(buf, 0, n); // throws once the program stops reading (recording done)
                    Levels lv = levels;
                    if (lv != null) lv.onLevel(loudness(buf, n));
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (rec != null) {
                try {
                    rec.stop();
                } catch (Exception ignored) {
                }
                rec.release();
                listening(-1);
            }
        }
    }

    /** RMS of 16-bit little-endian samples, on a -50..-10 dBFS scale mapped to 0..1. */
    static float loudness(byte[] b, int n) {
        double sum = 0;
        int count = n / 2;
        for (int i = 0; i + 1 < n; i += 2) {
            int v = (short) ((b[i] & 0xff) | (b[i + 1] << 8));
            sum += (double) v * v;
        }
        if (count == 0 || sum == 0) return 0;
        double db = 20 * Math.log10(Math.sqrt(sum / count) / 32768.0);
        return (float) Math.max(0, Math.min(1, (db + 50) / 40));
    }

    private static void listening(int d) {
        boolean was = active > 0;
        active += d;
        boolean now = active > 0;
        Host h = host;
        if (h != null && was != now) h.onListening(now);
    }
}
