package app.buddy.assistant;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * What the user says to a watch, turned into words by the voice engine chosen in Buddy's settings. The sound comes over the
 * connection while they talk and takes the place of the phone's microphone (Voice.listenTo). Only words come of it: what
 * is done with them the watch says in a message of its own.
 *
 * Only the watch ends it. The phone's recognizer ends by itself on a pause, so it is started again until then, and its words
 * are put together (WatchRules.Words).
 *
 * One at a time, for the first watch that asks. The connection's thread brings the sound, everything else is the main
 * thread's.
 */
final class WatchSpeech {
    /** After "that was all": an engine that says nothing for this long won't any more. */
    private static final long WORDS_MS = 60_000;
    /** The longest a watch may take for its two minutes of sound, from the start. */
    private static final long TALK_MS = 150_000;

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static WatchSpeech now;

    private final WatchLink.Conn k;
    /** The watch's own name for this dictation: every word it gets says which one it belongs to. */
    private final String talk;
    private final WatchRules.Pieces pieces = new WatchRules.Pieces();
    /** What the engine listens to now, in the microphone's place. */
    private MicServer.Capture sound;
    /** What came before the engine was ready for it; null: it is. Under this object's lock, as is what comes after. */
    private List<byte[]> early = new ArrayList<>();
    /** What an engine that ends by itself was given since it started: the rest it hasn't read is for its next start. */
    private final List<byte[]> given = new ArrayList<>();
    /** The engine ends by itself on a pause (Voice.endsByItself), as it was when the user began. */
    private boolean byItself;
    private WatchRules.Words words;
    /** When the engine started last. */
    private long runAt;
    /** The watch has sent everything, or its two minutes are full. */
    private volatile boolean said;
    /** The words came, or it was cancelled, or it went wrong. */
    private volatile boolean over;

    private WatchSpeech(WatchLink.Conn k, String talk) {
        this.k = k;
        this.talk = talk;
    }

    // ------------------------------------------------------------ from the connection

    /** talk{t, enc}: the user starts to speak. Their first words are on the way already. */
    static void start(WatchLink.Conn k, String talk, String enc) {
        final WatchSpeech s = new WatchSpeech(k, talk);
        WatchSpeech old = k.speech.getAndSet(s);
        if (old != null) old.cancel();
        main.post(() -> {
            if (!"pcm16".equals(enc)) s.fail(k.app().getString(R.string.watch_talk_failed));
            else s.begin();
        });
    }

    /** A piece of sound of the dictation that goes on. */
    void sound(byte[] data) {
        if (over || said) return;
        synchronized (this) {
            for (byte[] p : pieces.add(data)) take(p);
        }
        if (pieces.full()) end();
    }

    /** talkEnd: that was all. */
    static void end(WatchLink.Conn k, String talk) {
        WatchSpeech s = k.speech.get();
        if (s != null && s.talk.equals(talk)) s.end();
    }

    static void cancel(WatchLink.Conn k, String talk) {
        WatchSpeech s = k.speech.get();
        if (s != null && s.talk.equals(talk)) s.cancel();
    }

    /** The connection is over. */
    void gone() {
        cancel();
    }

    /** Under this object's lock. */
    private void take(byte[] piece) {
        if (early != null) {
            early.add(piece);
            return;
        }
        sound.put(piece);
        if (byItself) given.add(piece);
    }

    private void end() {
        if (said) return;
        said = true;
        synchronized (this) {
            byte[] rest = pieces.rest();
            if (rest != null) take(rest);
        }
        main.post(this::finish);
    }

    private void cancel() {
        main.post(this::stop);
    }

    // ------------------------------------------------------------ the engine, on the main thread

    private void begin() {
        if (over) return;
        if (!k.looks()) {
            fail(k.app().getString(R.string.watch_locked));
            return;
        }
        if (now != null) {
            fail(k.app().getString(R.string.watch_talk_busy));
            return;
        }
        now = this;
        byItself = Voice.endsByItself(k.app());
        words = new WatchRules.Words(byItself);
        listen();
        if (over) return;
        if (said) finish();
        main.postDelayed(this::end, TALK_MS);
    }

    /** The engine starts, with what came until now. */
    private void listen() {
        runAt = SystemClock.uptimeMillis();
        sound = new MicServer.Capture();
        String why = Voice.listenTo(k.app(), sound, engine);
        if (over) return; // (it ended before it began, and said why)
        if (why != null) {
            fail(why);
            return;
        }
        synchronized (this) {
            List<byte[]> l = early;
            early = null;
            for (byte[] p : l) take(p);
        }
    }

    /** The engine ended by itself on a pause, and the user said more after it, which it hasn't read. */
    private boolean more() {
        synchronized (this) {
            int from = Math.min(sound.taken, given.size());
            float[] loud = new float[given.size() - from];
            for (int i = 0; i < loud.length; i++) loud[i] = MicServer.loudness(given.get(from + i), given.get(from + i).length);
            return WatchRules.spoken(loud);
        }
    }

    /** The engine ended by itself while the user goes on: it starts again, with what it hasn't read of the sound. */
    private void again() {
        Voice.remoteOver();
        synchronized (this) {
            early = new ArrayList<>(given.subList(Math.min(sound.taken, given.size()), given.size()));
            given.clear();
        }
        listen();
        if (finishing && !over) Voice.finishRemote();
    }

    private final Voice.Listener engine = new Voice.Listener() {
        @Override
        public void onPartial(String text) {
            if (!over && text != null && !text.trim().isEmpty()) k.box.heard(heard(words.partial(text), false, null));
        }

        @Override
        public void onFinal(String text) {
            if (over) return;
            if (words.heard(text, finishing && !more())) again();
            else done();
        }

        @Override
        public void onEnd(String message) {
            if (over) return;
            if (message == null) { // without a word: the phone's own microphone was used meanwhile, which goes first
                fail(k.app().getString(R.string.watch_talk_taken));
                return;
            }
            boolean silent = message.equals(k.app().getString(R.string.voice_didnt_catch));
            // (one that opened this phone's microphone instead isn't given another chance to)
            if (!message.equals(k.app().getString(R.string.watch_talk_engine))
                    && words.nothing(silent, SystemClock.uptimeMillis() - runAt, finishing && !more())) again();
            else if (silent && byItself && !words.all().isEmpty()) done(); // (nothing more after the last pause)
            else fail(message);
        }
    };

    private boolean finishing;

    private void finish() {
        if (over || finishing || now != this || early != null) return; // (not begun yet: begin comes back here)
        finishing = true;
        if (pieces.total() == 0) {
            stop();
            tell(error(k.app().getString(R.string.voice_didnt_catch)));
            return;
        }
        Voice.finishRemote();
        main.postDelayed(() -> {
            if (over) return;
            stop();
            tell(ended(k.app().getString(R.string.watch_talk_failed)));
        }, WORDS_MS);
    }

    /** These are all the words. */
    private void done() {
        release();
        k.box.heard(null);
        tell(heard(words.all(), true, null));
    }

    /** The engine drops it. What it says about that isn't for the watch, which knows or is told by the caller. */
    private void stop() {
        if (over) return;
        over = true;
        if (now == this) Voice.cancelRemote();
        release();
    }

    private void fail(String why) {
        if (over) return;
        release();
        k.box.heard(null);
        tell(ended(why));
    }

    /** This dictation is over, and the engine is free for the phone and the next one. */
    private void release() {
        over = true;
        k.speech.compareAndSet(this, null); // (the next one may have begun on the connection's thread)
        if (now == this) {
            now = null;
            Voice.remoteOver();
        }
        if (sound != null) sound.end();
        synchronized (this) {
            given.clear();
        }
    }

    private void tell(String json) {
        if (!k.box.answer(json)) k.close();
    }

    /** why: it ended before the user did, so these words may be only a part. The watch doesn't send them by itself then. */
    private String heard(String text, boolean last, String why) {
        try {
            JSONObject o = new JSONObject().put("push", "heard").put("t", talk).put("text", WatchRules.clip(text.trim(), WatchWire.TEXT_MAX))
                    .put("final", last);
            if (why != null) o.put("error", why);
            return o.toString();
        } catch (JSONException e) {
            return "{}";
        }
    }

    /** It went wrong: why, with the words there are. */
    private String ended(String why) {
        String all = words == null ? "" : words.all();
        return all.isEmpty() ? error(why) : heard(all, true, why);
    }

    private String error(String why) {
        try {
            return new JSONObject().put("push", "heard").put("t", talk).put("error", why).toString();
        } catch (JSONException e) {
            return "{}";
        }
    }
}
