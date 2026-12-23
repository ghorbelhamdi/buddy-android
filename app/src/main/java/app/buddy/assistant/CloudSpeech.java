package app.buddy.assistant;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.FileOutputStream;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * Reads replies aloud with a voice that comes as sound over the network (ElevenLabs, a speech server of the user's own):
 * the queue, the playing, Stop, and the phone's voice when it fails. Each voice is a Source.
 */
final class CloudSpeech {
    private CloudSpeech() {
    }

    /** One of those voices. */
    interface Source {
        /** The text in the pieces it is asked for, in order: at least one. */
        List<String> pieces(String text);

        /** A piece as sound, in a format the phone plays; its error's message is shown as it is. Not the main thread. */
        byte[] audio(Context c, String text) throws Exception;

        /** What to say when it can't: a text with the error as %1$s. */
        int failed();
    }

    private static final Handler main = new Handler(Looper.getMainLooper());

    /** A reading: its text, what reads it if this voice can't, and the stop count it was asked under (generation). */
    private static final class Reading {
        final Source source;
        final String text;
        final CodexSpeech.Fallback fallback;
        final int gen;

        Reading(Source source, String text, CodexSpeech.Fallback fallback, int gen) {
            this.source = source;
            this.text = text;
            this.fallback = fallback;
            this.gen = gen;
        }
    }

    private static final LinkedBlockingQueue<Reading> queue = new LinkedBlockingQueue<>();
    private static Thread worker;
    private static volatile MediaPlayer player;
    private static volatile boolean busy;
    private static volatile int generation;

    static boolean active() {
        return busy || !queue.isEmpty();
    }

    /** Read aloud in the chosen voice; what can't be (an error) goes to the fallback, with the service's error shown. */
    static synchronized void speak(Context c, Source source, String text, CodexSpeech.Fallback fallback) {
        final Context app = c.getApplicationContext();
        queue.add(new Reading(source, text, fallback, generation));
        if (worker != null) return; // (it reads this too: it ends only under this lock, with nothing left)
        worker = new Thread(() -> {
            while (true) {
                Reading r = queue.poll();
                if (r == null) {
                    synchronized (CloudSpeech.class) {
                        if (queue.isEmpty()) {
                            worker = null;
                            return;
                        }
                    }
                    continue;
                }
                final int gen = r.gen;
                if (gen != generation) continue; // (asked before a Stop)
                busy = true; // (until the last piece was heard, also between two)
                List<String> pieces = null;
                int at = 0;
                try {
                    pieces = r.source.pieces(r.text);
                    Fetch next = new Fetch(app, r.source, pieces.get(0));
                    for (; at < pieces.size(); at++) {
                        byte[] mp3 = next.get(gen);
                        if (gen != generation) break; // stopped meanwhile
                        // the piece after this one is made while this one plays
                        if (at + 1 < pieces.size()) next = new Fetch(app, r.source, pieces.get(at + 1));
                        File f = new File(app.getCacheDir(), "speech.mp3");
                        try (FileOutputStream o = new FileOutputStream(f)) {
                            o.write(mp3);
                        }
                        play(f, gen);
                        if (gen != generation) break;
                    }
                } catch (Exception e) {
                    // all that wasn't read goes to the fallback at once, not piece by piece
                    final String why = e.getMessage(), said = pieces == null ? r.text
                            : String.join("", pieces.subList(at, pieces.size()));
                    if (gen != generation) continue;
                    main.post(() -> {
                        if (gen != generation) return; // (stopped while this waited its turn: not read after all)
                        android.widget.Toast.makeText(app, app.getString(r.source.failed(), why),
                                android.widget.Toast.LENGTH_LONG).show();
                        if (r.fallback != null) r.fallback.say(said);
                    });
                } finally {
                    busy = false;
                }
            }
        }, "cloud-speech");
        worker.start();
    }

    /** A piece on its way, on a thread of its own: Stop doesn't wait for a slow server. */
    private static final class Fetch {
        private byte[] audio;
        private Exception error;
        private boolean over;

        Fetch(Context app, Source source, String text) {
            new Thread(() -> {
                byte[] got = null;
                Exception why = null;
                try {
                    got = source.audio(app, text);
                } catch (Exception e) {
                    why = e;
                } catch (Throwable e) { // (out of memory, say: else the reading would wait for ever)
                    why = new Exception(String.valueOf(e));
                }
                synchronized (this) {
                    audio = got;
                    error = why;
                    over = true;
                    notifyAll();
                }
            }, "cloud-speech-fetch").start();
        }

        /** The piece once it's here (null: stopped meanwhile). */
        synchronized byte[] get(int gen) throws Exception {
            while (!over && gen == generation) wait(500);
            if (error != null) throw error;
            return audio;
        }
    }

    /** Plays it and waits until it has been heard (or stopped); one the phone can't play is an error. */
    private static void play(File f, int gen) throws Exception {
        final Object done = new Object();
        final boolean[] over = {false};
        final String[] error = {null};
        main.post(() -> {
            MediaPlayer mp = new MediaPlayer();
            try {
                mp.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
                mp.setDataSource(f.getAbsolutePath());
                mp.setOnCompletionListener(m -> finish(m, done, over));
                mp.setOnErrorListener((m, what, extra) -> {
                    error[0] = "the phone can't play this sound (" + what + ", " + extra + ")";
                    finish(m, done, over);
                    return true;
                });
                mp.prepare();
                if (gen != generation) {
                    finish(mp, done, over);
                    return;
                }
                player = mp;
                mp.start();
            } catch (Exception e) {
                error[0] = "the phone can't play this sound (" + e.getMessage() + ")";
                finish(mp, done, over);
            }
        });
        synchronized (done) {
            while (!over[0] && gen == generation) done.wait(500);
        }
        if (error[0] != null && gen == generation) throw new Exception(error[0]);
    }

    private static void finish(MediaPlayer m, Object done, boolean[] over) {
        try {
            m.release();
        } catch (Exception ignored) {
        }
        if (player == m) player = null;
        synchronized (done) {
            over[0] = true;
            done.notifyAll();
        }
    }

    static void stop() {
        queue.clear();
        generation++;
        main.post(() -> {
            MediaPlayer p = player;
            player = null;
            if (p != null) try {
                p.stop();
                p.release();
            } catch (Exception ignored) {
            }
        });
    }
}
