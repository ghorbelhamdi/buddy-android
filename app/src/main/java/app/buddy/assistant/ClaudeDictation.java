package app.buddy.assistant;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

/**
 * Voice input through Claude Code's own /voice (Anthropic's speech-to-text on the user's Claude plan).
 * /voice only exists in Claude Code's interactive screen, so Buddy keeps a hidden Claude Code session in
 * Buddy's Linux, holds its push-to-talk key (space) while the user talks, feeds it the phone's microphone
 * (MicServer + the stand-in arecord), then reads the words from the prompt and clears it. Nothing is ever
 * sent as a message in that session.
 */
final class ClaudeDictation {
    /** Languages Claude Code's dictation supports (its own list). */
    static final java.util.Set<String> SUPPORTED = new java.util.HashSet<>(java.util.Arrays.asList(
            "en", "es", "fr", "ja", "de", "pt", "it", "ko", "hi", "id", "ru", "pl", "tr", "nl", "uk", "el", "cs", "da", "sv", "no"));
    static final String DIR = "/root/dictation";

    private static final Handler main = new Handler(Looper.getMainLooper());
    /** The dictation stops here (about 2,000 words); read exactly up to 15,780 in tests. */
    static final int SAFE_CHARS = 12_000;
    /** How long the words must stand still, with Claude no longer transcribing, before they count as all in. */
    static final long SETTLE_MS = 600;
    private static TermSession session;
    private static String sessionLang;

    /**
     * One recording. Claude writes one at a time, so a recording started while earlier ones are
     * still being written waits in line, its audio kept from the tap (its own capture), and gets Claude's session next.
     */
    private static final class Job {
        final Voice.Listener l;
        final Object owner;
        final Context app;
        final String code;
        final EndOfSpeech eos;
        MicServer.Capture cap;
        /** holding: Claude's key is held for it; finishing: the user is done; done: over (or cancelled). */
        boolean holding, finishing, reading, done;
        /** Cancelled once Claude had it: no answer to anyone, but its words are let in and cleared before the next. */
        boolean discard;
        long holdStart, asked, headSince;
        String lastText = "";
        /** When lastText last changed. */
        long wordsAt;

        /** The user is done talking, by this level: they paused, or only a noise goes on after their words. */
        boolean over(float v) {
            return eos.feed(v) || !lastText.isEmpty() && eos.noiseLeft(wordsAt, System.currentTimeMillis());
        }

        Job(Voice.Listener l, Object owner, Context app, String code, EndOfSpeech eos) {
            this.l = l;
            this.owner = owner;
            this.app = app;
            this.code = code;
            this.eos = eos;
        }
    }

    /** In order; the first has Claude's session (or waits for it to start). */
    private static final java.util.ArrayList<Job> jobs = new java.util.ArrayList<>();

    private ClaudeDictation() {
    }

    static boolean supports(String bcp47) {
        return SUPPORTED.contains(bcp47.split("-")[0].toLowerCase(java.util.Locale.ROOT));
    }

    /** A recording is going on or being written (cancelled ones only being cleared don't count). */
    static boolean active() {
        for (Job j : jobs) if (!j.discard) return true;
        return false;
    }

    /** Only recordings already finished, being written: a new one may wait in line. */
    static boolean onlyWriting() {
        boolean any = false;
        for (Job j : jobs) {
            if (j.discard) continue;
            if (!j.finishing) return false;
            any = true;
        }
        return any;
    }

    /** Its hidden Claude Code session is up (it stays a while after listening ends). */
    static boolean running() {
        TermSession s = session;
        return s != null && !s.exited;
    }

    /** Start listening (the hidden session starts first if needed: a few seconds the first time). */
    static String listen(Context c, String lang, Voice.Listener l) {
        return listen(c, lang, l, l);
    }

    /** owner: what {@link #cancel(Object)} knows this recording by. */
    static String listen(Context c, String lang, final Voice.Listener l, Object owner) {
        return listen(c, lang, l, owner, null);
    }

    /** audio: a recording kept from before (Redo after an Undo): written from that, not the mic. */
    static String listen(Context c, String lang, final Voice.Listener l, Object owner, MicServer.Capture audio) {
        if (!SetupState.planSignedIn(c, "claude")) return c.getString(R.string.dictation_claude_sign_in);
        final Context app = c.getApplicationContext();
        final String code = code(lang);
        final Job j = new Job(l, owner, app, code, new EndOfSpeech(Voice.pauseMs())); // the pause chosen in Settings (issue #118)
        jobs.add(j);
        l.onPartial("");
        if (audio != null) { // (its turn in line, then written like any other)
            audio.stop();
            j.cap = audio;
            if (jobs.get(0) == j) run(j);
            finish(j);
            return null;
        }
        // recording starts now; Claude gets it all once its recorder is up (or once the ones before it are written)
        j.cap = MicServer.capture(app, v -> main.post(() -> {
            if (j.done || j.finishing) return;
            l.onLevel(v);
            if (j.over(v) && !Voice.overPauses()) finish(j); // the user paused: send
        }));
        boolean captured = j.cap != null;
        if (!captured) j.cap = MicServer.Capture.none();
        l.onStatus(captured ? null
                : app.getString(ready(code) ? R.string.dictation_starting : R.string.dictation_starting_claude));
        if (jobs.get(0) == j) run(j);
        return null;
    }

    /** Its turn: Claude's session (started if needed), then its key held. */
    private static void run(final Job j) {
        j.headSince = System.currentTimeMillis();
        new Thread(() -> {
            try {
                MicServer.start(j.app, null); // before voice mode: Claude Code tests the microphone when it turns on
                ensureSession(j.app, j.code);
                main.post(() -> startHolding(j));
            } catch (Exception e) {
                main.post(() -> end(j, j.app.getString(R.string.dictation_claude_start_failed, e.getMessage())));
            }
        }, "claude-dictation").start();
    }

    /** The first is over: the next one in line gets the session; none, the microphone server goes. */
    private static void next() {
        if (jobs.isEmpty()) {
            MicServer.levels = null;
            MicServer.release();
        } else if (jobs.get(0).headSince == 0) run(jobs.get(0));
    }

    /** Start the hidden session ahead of time (a chat opened), so the first tap on the mic is quick. */
    static void prepare(Context c, String lang) {
        if (!SetupState.planSignedIn(c, "claude") || ready(code(lang))) return;
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            try {
                MicServer.start(app, null);
                ensureSession(app, code(lang));
            } catch (Exception ignored) {
            } finally {
                main.post(() -> {
                    if (jobs.isEmpty()) MicServer.release();
                });
            }
        }, "claude-dictation-prep").start();
    }

    private static String code(String lang) {
        return lang.split("-")[0].toLowerCase(java.util.Locale.ROOT);
    }

    private static boolean ready(String code) {
        return session != null && !session.exited && code.equals(sessionLang);
    }

    /** The user is done with the recording going on: its words come once Claude has written them. */
    static void finish() {
        for (Job j : jobs) {
            if (!j.done && !j.discard && !j.finishing) {
                finish(j);
                return;
            }
        }
    }

    /** Stop its microphone, keep holding until Claude has every bit, then read the words. */
    private static void finish(final Job j) {
        if (j.done || j.finishing) return;
        j.finishing = true;
        j.cap.stop();
        if (!j.discard) j.l.onStatus(BuddyApp.str(R.string.dictation_transcribing));
        j.asked = System.currentTimeMillis();
        main.post(new Runnable() {
            @Override
            public void run() {
                if (j.done) return;
                long now = System.currentTimeMillis();
                if (!j.holding) { // Claude is still starting, or earlier recordings are being written: the audio waits
                    // (45 s from when the user finished, as before; from its turn if it waited in line past that)
                    if (j.headSince > 0 && now - Math.max(j.asked, j.headSince) > 45_000) {
                        end(j, BuddyApp.str(R.string.dictation_claude_no_start));
                    } else main.postDelayed(this, 100);
                    return;
                }
                // (from when it was asked, or when its turn came if it waited in line)
                long since = Math.max(j.asked, j.holdStart);
                boolean delivered = j.discard || now - j.holdStart > 800 && now - since > 500 && (j.cap.drained || now - since > 5000)
                        // Claude Code only finalizes if its per-recording voice_stream socket is
                        // already connected; released earlier, the words are dropped silently. Interim words in the box
                        // mean it is connected; without them hold (silence) up to 5 s from the start
                        && (!promptText().isEmpty() || now - j.holdStart > 5000);
                if (!delivered && now - since < 15_000) {
                    main.postDelayed(this, 50);
                    return;
                }
                j.holding = false; // releases the key: Claude transcribes
                readResult(j);
            }
        });
    }

    private static void readResult(final Job j) {
        if (j.reading) return;
        j.reading = true;
        main.postDelayed(new Runnable() {
            final long started = System.currentTimeMillis();
            long lastChange = started;
            /** Claude was seen transcribing, or the words changed, since the key was let go. */
            boolean moved;

            @Override
            public void run() {
                if (j.done) return;
                String t = promptText();
                boolean working = busy();
                if (!t.equals(j.lastText)) {
                    j.lastText = t;
                    lastChange = System.currentTimeMillis();
                    moved = true;
                    if (!j.discard) j.l.onPartial(t);
                }
                if (working) moved = true;
                long waited = System.currentTimeMillis() - started;
                // the words are in once Claude's status no longer says it is transcribing and they stood still a moment
                // (was 1.2 s: the box stayed locked about 2 s after Pause, so a tap to place the cursor seemed lost)
                // (until then the old, longer wait: its status may flip between recording and transcribing for a moment)
                boolean settled = System.currentTimeMillis() - lastChange > (moved ? SETTLE_MS : 1200) && !working;
                boolean over = j.discard ? settled && waited > 1500 : settled && (!t.isEmpty() || waited > 3000);
                if (over || waited > 20_000) {
                    clearPrompt();
                    boolean tell = !j.discard;
                    over(j);
                    if (!tell) return;
                    if (t.isEmpty()) j.l.onEnd(BuddyApp.str(R.string.dictation_no_speech));
                    else j.l.onFinal(t);
                    return;
                }
                main.postDelayed(this, 100);
            }
        }, 300);
    }

    /** It's over: out of the line, its audio forgotten, the next one's turn. */
    private static void over(Job j) {
        j.done = true;
        j.holding = false;
        j.cap.end();
        boolean first = !jobs.isEmpty() && jobs.get(0) == j;
        jobs.remove(j);
        if (first || jobs.isEmpty()) next();
    }

    /** Everything stops (the user cancelled, the screen went...). */
    static void cancel() {
        java.util.ArrayList<Job> all = new java.util.ArrayList<>(jobs);
        jobs.clear();
        for (Job j : all) {
            j.done = true;
            j.holding = false;
            j.cap.end();
        }
        MicServer.levels = null;
        MicServer.release();
        if (session != null && !session.exited) clearPrompt();
        for (Job j : all) if (!j.discard) j.l.onEnd(null);
    }

    /**
     * Only the recording started for owner stops (answering onEnd(null)), the rest of the line
     * goes on. False if there's none.
     */
    static boolean cancel(Object owner) {
        Job j = null;
        for (Job x : jobs) if (x.owner == owner && !x.discard && !x.done) j = x;
        if (j == null) return false;
        if (jobs.get(0) == j && j.holding || j.reading) { // Claude has it: let its words in, then clear them
            j.discard = true;
            j.cap.end();
            if (!j.finishing) finish(j);
        } else {
            over(j); // (waiting in line, or Claude still starting for it: its thread finds it done)
        }
        j.l.onEnd(null);
        return true;
    }

    /**
     * Undo before its words came: the recording started for owner leaves the line silently (no
     * answer), but its audio is kept and given back, to be written later if Redo wants it. Null if there's none.
     */
    static MicServer.Capture detach(Object owner) {
        Job j = null;
        for (Job x : jobs) if (x.owner == owner && !x.discard && !x.done) j = x;
        if (j == null) return null;
        MicServer.Capture k = j.cap;
        k.stop();
        j.cap = MicServer.Capture.none(); // (the job's end doesn't forget the kept audio)
        if (MicServer.feed == k) MicServer.feed = null;
        if (jobs.get(0) == j && j.holding || j.reading) { // Claude has it: let its words in, then clear them
            j.discard = true;
            if (!j.finishing) finish(j);
        } else {
            over(j);
        }
        return k;
    }

    private static void end(Job j, String message) {
        if (j.done) return;
        boolean tell = !j.discard;
        over(j);
        if (tell) j.l.onEnd(message);
    }

    // ------------------------------------------------------------- the hidden session

    private static synchronized void ensureSession(Context c, String lang) throws Exception {
        if (session != null && !session.exited && lang.equals(sessionLang)) return;
        if (session != null) session.finish();
        session = null;
        sessionLang = null; // (set once it can take words: one that failed to start is not used again)
        // first-run answers, folder trust, and the dictation language for this folder only
        // Claude Code's /voice checks that SoX is installed; recording itself goes through Buddy's stand-in rec/arecord
        String out = Linux.exec(c, "set -e; command -v sox >/dev/null || " + Linux.apk(60) + "add -q sox; mkdir -p " + DIR + "/.claude; f=/root/.claude.json; [ -s $f ] || echo '{}' > $f;"
                + " jq --arg d " + DIR + " '.hasCompletedOnboarding=true | .theme=(.theme // \"dark\")"
                + " | .fullscreenUpsellSeenCount=99 | .hasSeenAutoDefaultNotice=true"
                + " | .projects[$d].hasTrustDialogAccepted=true | .projects[$d].hasCompletedProjectOnboarding=true' $f"
                + " > /tmp/claude-d.json && cat /tmp/claude-d.json > $f;"
                + " echo '{\"language\": \"" + lang + "\", \"voiceEnabled\": true}' > " + DIR + "/.claude/settings.json; echo PREP_OK", 120);
        if (!out.contains("PREP_OK")) throw new Exception(Linux.lockNote(c, out.trim()));
        // stderr off the screen: the sound library's complaints would otherwise be read back as the words
        session = TermSession.startHidden(c, 200, 200, // Was 30x100, its box overflowed at ~950 characters
                "cd " + DIR + " && exec claude 2>>/tmp/dictation.err");
        // wait for the prompt, then switch voice mode on (hold to talk)
        long until = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < until && !session.exited && !session.emulator.screenText().contains("❯")) {
            Thread.sleep(300);
        }
        if (session.exited || !session.emulator.screenText().contains("❯")) throw new Exception(c.getString(R.string.dictation_claude_code_no_start));
        Thread.sleep(400);
        session.write("/voice hold\r");
        // voice mode can take seconds to come on; held before that, the key only types spaces and the words are lost
        long asked = System.currentTimeMillis();
        do Thread.sleep(100);
        while (!session.exited && ClaudePrompt.voiceStarting(session.emulator.screenText(), System.currentTimeMillis() - asked));
        if (session.exited) throw new Exception(c.getString(R.string.dictation_claude_code_no_start));
        clearPrompt();
        sessionLang = lang;
    }

    /** Hold space: Claude Code's push-to-talk works from key repeat, so keep pressing it while the user talks. */
    private static void startHolding(final Job j) {
        if (j.done || jobs.isEmpty() || jobs.get(0) != j) return;
        clearPrompt(); // in case a cancelled recording's words arrived late
        MicServer.feed = j.cap; // (its recorder gets this recording's audio, not a later one's)
        j.cap.drained = false;
        j.holdStart = System.currentTimeMillis();
        j.holding = true;
        if (!j.finishing) j.l.onStatus(null);
        main.post(new Runnable() {
            int n;

            @Override
            public void run() {
                if (!j.holding || j.done) return;
                session.write(" ");
                if (++n % 5 == 0 && !j.discard) { // show what Claude has heard so far (every 0.2 s: a read takes under 1 ms)
                    String t = promptText();
                    if (!t.equals(j.lastText)) {
                        j.lastText = t;
                        j.wordsAt = System.currentTimeMillis();
                        j.l.onPartial(t);
                    }
                    // Claude's box holds about 18,000 characters in the 200x200 terminal;
                    // past that its start scrolls out of sight and is lost. Stop well before, the words kept as a draft
                    if (!j.finishing && t.length() > SAFE_CHARS) {
                        if (Voice.remote) Voice.finishRemote(); // (the watch gets the words so far)
                        else Voice.interruptListening();
                    }
                }
                main.postDelayed(this, 40);
            }
        });
    }

    private static boolean busy() {
        // Only Claude Code's status lines, not the words in its box: saying "transcribing" kept
        // it "busy" for 20 s
        String s = session == null ? "" : ClaudePrompt.outsideBox(session.emulator.screenText()).toLowerCase(java.util.Locale.ROOT);
        return s.contains("transcribing") || s.contains("recording") || s.contains("listening");
    }

    /** Text in Claude Code's input box. */
    static String promptText() {
        return session == null ? "" : ClaudePrompt.text(session.emulator.screenText());
    }

    private static void clearPrompt() {
        if (session == null) return;
        for (int i = 0; i < 4; i++) session.write("\u0015"); // ctrl+u: delete to line start
    }
}
