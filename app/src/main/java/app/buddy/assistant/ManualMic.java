package app.buddy.assistant;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

/**
 * The composer's mic, by hand like WhatsApp's; no pause ends it, the user decides.
 * <ul>
 * <li>A tap records: the bar shows the words heard, Delete on the left, Stop in the middle (the words go to the box,
 * not sent), Send on the right.</li>
 * <li>Held, it records while held and sends when let go; slid left it's deleted, slid up it's locked and goes on as
 * after a tap.</li>
 * </ul>
 * The phone's own recognizer ends by itself on a pause: it's started again at once and its words joined. Hands-free
 * listening (the assistant button, Bluetooth, the listening screen, cards) keeps ending on a pause, elsewhere.
 */
final class ManualMic {
    interface Host {
        Context context();

        /** The box's text now. */
        String draft();

        void setDraft(String text);

        /** Sends the box. */
        void send();

        /** The recording bar up or down; while held, the composer (and its mic under the finger) stays. */
        void showRecording(boolean on, boolean held);

        VoiceBar bar();

        void toast(String s);

        /** False (and asks for the microphone itself) when it can't record. */
        boolean micReady();

        /** Something besides the text goes with Send (attachments): Send with no words still sends. */
        default boolean attachments() {
            return false;
        }

        /** The text box itself (for the "being written" dots after the words); null: none shown. */
        default android.widget.EditText box() {
            return null;
        }
    }

    private static final String SEND = "send", DRAFT = "draft", TRASH = "trash", PAUSE = "pause", UNDO = "undo";

    /** One dictation of the bar (Undo goes back to how the box, the time and the waves were before it). */
    private static final class Take {
        /** The box before it (null in the queue: after the words of the ones before it, still coming). */
        final String before;
        final long elapsed;
        final Object waves;
        /** The queue (Claude's dictation): its words so far, and whether more are coming. */
        String words = "";
        boolean pending;
        Voice.Listener ear;

        Take(String before, long elapsed, Object waves) {
            this.before = before;
            this.elapsed = elapsed;
            this.waves = waves;
        }
    }

    private final java.util.ArrayList<Take> takes = new java.util.ArrayList<>();
    private Host host;
    /** active: the recording bar is up (recording, or paused); paused: between two recordings of it. */
    private boolean active, held, paused;
    /** before: the box before this recording; sessionBefore: before the bar came up (Delete goes back to it). */
    private String before = "", sessionBefore = "", heard = "", partial = "", end;
    /** Whether anyone spoke in this recording: the same check as the pause after speech (against the room's noise). */
    private EndOfSpeech speech = new EndOfSpeech(0);
    /** The loudest level heard in this recording; under {@link #SILENT} the microphone heard plainly nothing. */
    private float loudest;
    private static final float SILENT = 0.05f;
    /** The phone's recognizer's failed runs in a row (see MicRules.Retries); when its current run began. */
    private final MicRules.Retries retries = new MicRules.Retries();
    private long runAt;
    /** When the recording now going on began (for MicRules.HELD_MAX_MS); 0: none. */
    private long recordingSince;
    /** Slid away: the mic is falling into the bin, and the recording is deleted once it's in. */
    private boolean binning;
    private View micView;
    private boolean resumeWanted;
    /** The held mic was let go (its Send): sent only with words dictated, never the box's typed text alone. */
    private boolean letGo;
    /**
     * Claude's dictation writes one recording at a time, so recordings queue: Pause is at once
     * (its words come later), Resume records at once even while earlier ones are still being written, Send waits for
     * them all. live: the take recording now; sendWanted: Send once they're all in; closeWanted: the bar goes then.
     */
    private boolean queue, sendWanted, closeWanted;
    private Take live;

    ManualMic(Host host) {
        this.host = host;
    }

    boolean active() {
        return active;
    }

    /** Its own listening is on (recording, or its words still coming); false paused with every word in. */
    boolean listensNow() {
        return active && !(paused && !anyPending());
    }

    /** A Send is waiting for its words (they're sent once in). */
    boolean sending() {
        return active && (sendWanted || SEND.equals(end));
    }

    private Runnable whenDone;

    /** Once, when the bar next goes (sent, deleted, ended). */
    void whenDone(Runnable r) {
        whenDone = r;
    }

    /** A tap on the mic: records (or, when other listening is on, ends that as before). */
    void tap() {
        if (active) {
            stop();
            return;
        }
        if (Voice.listening()) { // hands-free listening (the assistant button): its words, as a tap did before
            Voice.finishListening();
            return;
        }
        start(false);
    }

    /** The bar's Send, or the mic let go while held: what the box has is sent (nothing: a hint, not sent). */
    void send() {
        if (queue) {
            sendQ();
            return;
        }
        if (paused) finish(SEND);
        else end(SEND, () -> Voice.finishListening());
    }

    /** The bar's Pause (the words stay in the box, the bar stays, with Resume), or its Resume. */
    void stop() {
        if (queue) {
            stopQ();
            return;
        }
        if (paused) resume();
        else end(PAUSE, Voice::interruptListening);
    }

    /** The bar's Delete, or the mic slid left: the dictation going on (or the last, paused) goes; the rest stays. */
    void trash() {
        if (!active) return;
        binning = false;
        if (lastIsEdit()) { // the last thing done was the user's own change to the text: that goes first
            undoEdit();
            return;
        }
        if (queue) {
            trashQ();
            return;
        }
        if (takes.size() >= 2) { // a later dictation: Undo, back to how it was after the one before
            if (paused) {
                keepForRedo(null, takes.get(takes.size() - 1));
                undo();
            } else {
                clearRedos(); // (its words never came: nothing to put back)
                end(UNDO, Voice::stopListening);
            }
        } else if (paused) finish(TRASH);
        else end(TRASH, Voice::stopListening);
    }

    /** Undo held down: the whole box is emptied and the bar goes. */
    private void clearAll() {
        if (!active) return;
        if (queue) {
            dropPending();
            takes.clear();
            before = "";
            done();
            put("");
            return;
        }
        takes.clear();
        before = "";
        if (paused) {
            done();
            put("");
        } else end(TRASH, Voice::stopListening);
    }

    private void undo() {
        Take t = takes.remove(takes.size() - 1);
        put(t.before);
        before = t.before;
        paused = true;
        Voice.setHeld(false);
        host.bar().paused(true);
        host.bar().restore(t.elapsed, t.waves);
        refreshUndo();
    }

    private void end(String how, Runnable action) {
        if (!active || paused) return;
        if (end != null) { // still waiting for the last words: the buttons still work
            if (PAUSE.equals(end) && PAUSE.equals(how)) { // (Resume tapped meanwhile: on again once they're in)
                resumeWanted = !resumeWanted;
                host.bar().paused(!resumeWanted);
            }
            else if (SEND.equals(how) || TRASH.equals(how) || UNDO.equals(how)) {
                end = how;
                if (!SEND.equals(how)) Voice.stopListening(); // (its words aren't wanted: no waiting for them)
            }
            return;
        }
        end = how;
        resumeWanted = false;
        if (PAUSE.equals(how)) host.bar().paused(true); // the time and the waves stop at once
        // Send with plainly nothing said (the microphone near silent all along): at once, no wait or error. Never for
        // Pause: its words, however few, are always waited for (and nothing heard just writes nothing)
        if (SEND.equals(how) && heard.isEmpty() && partial.trim().isEmpty() && !speech.spoke() && loudest < SILENT) {
            Voice.stopListening(); // (it may answer at once, ending this itself)
            if (end != null) deliver("");
            return;
        }
        if (Voice.engineListening()) action.run();
        else deliver(heard); // (between two runs of the phone's recognizer)
    }

    private boolean start(boolean holding) {
        if (!host.micReady()) return false;
        sessionBefore = plain().trim();
        if (micView != null && micView.getParent() instanceof View && micView.getWidth() > 0) { // (Send goes there)
            int[] p = new int[2];
            ((View) micView.getParent()).getLocationOnScreen(p);
            host.bar().micAt(p[0] + micView.getLeft() + micView.getWidth() / 2f, p[1] + micView.getTop() + micView.getHeight() / 2f);
        }
        active = true;
        paused = false;
        held = holding;
        letGo = false;
        queue = Voice.queues(host.context());
        sendWanted = closeWanted = false;
        live = null;
        host.showRecording(true, holding);
        host.bar().byHand();
        host.bar().paused(false);
        takes.clear();
        takes.add(new Take(sessionBefore, 0, null));
        edits.clear();
        watchBox();
        binning = false;
        lockTick.run();
        host.bar().setUndo(false);
        host.bar().onClearAll(this::clearAll);
        host.bar().onRedo(this::redo);
        clearRedos();
        if (queue ? !listenQ(takes.get(0)) : !listen()) {
            done();
            return false;
        }
        return true;
    }

    /** Resume after Pause: a new recording, its words after the box's. */
    private void resume() {
        if (!paused) return;
        takes.add(new Take(plain().trim(), host.bar().elapsed(), host.bar().waveSnapshot()));
        host.bar().setUndo(true);
        paused = false;
        host.bar().paused(false);
        if (!listen()) {
            takes.remove(takes.size() - 1);
            refreshUndo();
            paused = true;
            host.bar().paused(true);
        }
    }

    private boolean listen() {
        clearRedos(); // (a new recording: what was undone stays undone)
        before = plain().trim();
        heard = partial = "";
        speech = new EndOfSpeech(0);
        loudest = 0;
        end = null;
        recording();
        Voice.setHeld(true); // no pause or longest recording ends it (see Voice.endpoint, EndOfSpeech's callers)
        String err = Voice.listen(host.context(), listener);
        if (err != null) {
            Voice.setHeld(false);
            host.toast(err);
            return false;
        }
        return true;
    }

    /** A recording begins (or goes on after Resume): its own count of the recognizer's failures, its time, its call. */
    private void recording() {
        retries.reset();
        runAt = recordingSince = android.os.SystemClock.uptimeMillis();
        android.media.AudioManager am = (android.media.AudioManager) host.context().getSystemService(Context.AUDIO_SERVICE);
        startedInCommunication = am != null && am.getMode() == android.media.AudioManager.MODE_IN_COMMUNICATION;
    }

    private void again() {
        runAt = android.os.SystemClock.uptimeMillis();
        String err = Voice.listen(host.context(), listener);
        if (err != null) {
            host.toast(err);
            deliver(heard);
        }
    }

    private void done() {
        if (dotsSpan != null && !plain().equals(host.draft())) put(plain());
        dots(false);
        if (!following) {
            following = true;
            jump(false);
        }
        edits.clear();
        clearRedos();
        handler.removeCallbacks(lockTick);
        lockBox(false);
        if (queue) dropPending();
        dots(false);
        live = null;
        sendWanted = closeWanted = false;
        active = held = paused = binning = letGo = false;
        recordingSince = 0;
        Voice.setHeld(false);
        host.showRecording(false, false);
        Runnable r = whenDone;
        whenDone = null;
        if (r != null) r.run();
    }

    private void deliver(String words) {
        String how = end;
        end = null;
        if (TRASH.equals(how)) {
            finish(TRASH);
            return;
        }
        if (UNDO.equals(how)) {
            undo();
            return;
        }
        put(join(before, words));
        if (PAUSE.equals(how)) { // the bar stays, with Resume
            paused = true;
            Voice.setHeld(false);
            host.bar().paused(true);
            if (resumeWanted) {
                resumeWanted = false;
                resume();
            }
            return;
        }
        if (SEND.equals(how)) finish(SEND);
        else done();
    }

    /** The bar goes: deleted (the box as before it came up) or sent (if the box has anything; else a hint). */
    private void finish(String how) {
        boolean released = letGo;
        done();
        if (TRASH.equals(how)) {
            put(before); // (only the last dictation: what was in the box when it started stays)
        } else if (SEND.equals(how)) {
            if (!plain().equals(host.draft())) put(plain()); // (never the dots)
            // (let go with nothing dictated: the box stays as it was, unsent; see MicRules.sends)
            if (MicRules.sends(released, plain(), sessionBefore, host.attachments())) host.send();
            else if (micView != null) {
                final View m = micView;
                m.postDelayed(() -> tip(m, R.string.voice_bar_no_words), 80); // (once the composer is back)
            }
        }
    }

    // ------------------------------------------------------------------ the queue (Claude's dictation)

    /** The box after the first n takes: each one's words after the ones before it (or after its own start's box). */
    private String upTo(int n) {
        String s = "";
        for (int i = 0; i < n && i < takes.size(); i++) {
            Take t = takes.get(i);
            if (t.before != null) s = t.before;
            s = join(s, t.words);
        }
        return s;
    }

    private boolean anyPending() {
        for (Take t : takes) if (t.pending) return true;
        return false;
    }

    /** Stops what's still recording or being written (their words aren't wanted). */
    private void dropPending() {
        live = null;
        for (Take t : new java.util.ArrayList<>(takes)) {
            if (!t.pending) continue;
            t.pending = false;
            Voice.cancel(t.ear);
        }
    }

    private boolean listenQ(Take t) {
        clearRedos(); // (a new recording: what was undone stays undone)
        heard = partial = "";
        speech = new EndOfSpeech(0);
        loudest = 0;
        end = null;
        recording();
        t.words = "";
        t.pending = true;
        t.ear = new Ear(t);
        live = t;
        Voice.setHeld(true); // no pause or longest recording ends it
        String err = Voice.listen(host.context(), t.ear, true);
        if (err != null) {
            t.pending = false;
            live = null;
            Voice.setHeld(false);
            host.toast(err);
            return false;
        }
        return true;
    }

    /** Pause: at once (its words come when Claude has written them); Resume: a new recording at once. */
    private void stopQ() {
        if (sendWanted) return; // (sending: as before, only Delete changes it)
        if (paused) {
            resumeQ();
            return;
        }
        if (live == null) return;
        Take t = live;
        live = null;
        paused = true;
        Voice.setHeld(false);
        host.bar().paused(true);
        if (t.words.trim().isEmpty() && partial.trim().isEmpty() && !speech.spoke() && loudest < SILENT) {
            t.pending = false; // plainly silent: nothing to write, so it doesn't hold up the line
            Voice.cancel(t.ear);
            drain();
            return;
        }
        Voice.finishListening();
        show(upTo(takes.size())); // (the dots: being written)
    }

    private void resumeQ() {
        if (!paused) return;
        // nothing being written: after the box as it is (the user may have changed it); else after their words
        Take t = new Take(anyPending() ? null : plain().trim(), host.bar().elapsed(), host.bar().waveSnapshot());
        takes.add(t);
        host.bar().setUndo(true);
        paused = false;
        host.bar().paused(false);
        if (!listenQ(t)) {
            takes.remove(t);
            refreshUndo();
            paused = true;
            host.bar().paused(true);
        }
    }

    private void sendQ() {
        if (sendWanted) return;
        if (live != null) {
            Take t = live;
            // plainly nothing said and nothing else coming: at once, no wait or error (as before)
            if (t.words.trim().isEmpty() && partial.trim().isEmpty() && !speech.spoke() && loudest < SILENT) {
                live = null;
                t.pending = false;
                Voice.cancel(t.ear);
                if (!anyPending()) {
                    put(upTo(takes.size()));
                    finish(SEND);
                    return;
                }
                sendWanted = true;
                return;
            }
            live = null;
            sendWanted = true;
            Voice.finishListening();
            show(upTo(takes.size())); // (the dots: being written)
            return;
        }
        if (anyPending()) sendWanted = true;
        else finish(SEND);
    }

    /** Delete (or Undo, after the first take): the last take goes, even if it's still recording or waiting. */
    private void trashQ() {
        sendWanted = false;
        Take t = takes.get(takes.size() - 1);
        boolean was = t.pending;
        if (takes.size() >= 2 && tracking()) keepForRedo(null, t); // (all its words in: Redo can put them back)
        else if (!(takes.size() >= 2 && was)) clearRedos();
        if (t == live) live = null;
        if (t.pending) {
            t.pending = false;
            MicServer.Capture audio = takes.size() >= 2 ? Voice.detach(t.ear) : null;
            if (audio != null) { // still recording or being written: its audio is kept, for Redo to have it written
                keepForRedo(null, t);
                redos.get(redos.size() - 1).audio = audio;
            } else {
                if (takes.size() >= 2) clearRedos();
                Voice.cancel(t.ear);
            }
        }
        if (takes.size() >= 2) {
            takes.remove(takes.size() - 1);
            show(t.before != null ? t.before : upTo(takes.size()));
            paused = true;
            Voice.setHeld(false);
            host.bar().paused(true);
            host.bar().restore(t.elapsed, t.waves);
            refreshUndo();
            drain();
        } else {
            before = t.before == null ? "" : t.before;
            finish(TRASH);
        }
    }

    /** Some take (not the one recording) is still being written by Claude. */
    private boolean writing() {
        for (Take t : takes) if (t.pending && t != live) return true;
        return false;
    }

    /** The box shows text, and after it, while Claude is still writing, the dots. */
    private void show(String text) {
        self = true;
        try {
            showIn(text);
        } finally {
            self = false;
        }
    }

    private void showIn(String text) {
        keepPlace(() -> host.setDraft(text));
        boolean on = active && dotsWanted();
        android.widget.EditText box = host.box();
        if (on && box != null) {
            android.text.Editable e = box.getText();
            int at = e.length();
            e.append(at == 0 ? DOTS : " " + DOTS);
            dotsSpan = new Dots();
            e.setSpan(dotsSpan, e.length() - DOTS.length(), e.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (following) box.setSelection(at); // (the cursor after the words, not the dots)
        }
        dots(on);
    }

    /**
     * The dots after the words: words still to come. Claude still writing earlier takes; any engine finishing after
     * Pause or Send; or one that shows no words while it listens (Parakeet).
     */
    private boolean dotsWanted() {
        if (queue) return writing();
        if (!Voice.engineListening()) return false;
        return PAUSE.equals(end) || SEND.equals(end) || Voice.silentWhileListening(host.context());
    }

    /** It shows (or goes) as the engine starts and ends, also when no words come to rewrite the box. */
    private void refreshDots() {
        android.widget.EditText box = host.box();
        if (box == null) return;
        boolean has = dotsSpan != null && box.getText().getSpanStart(dotsSpan) >= 0;
        if (has != (active && dotsWanted())) show(plain());
        else if (has && dotsAnim == null) dots(true); // (a new box, the panel rebuilt: the dots came with its text)
    }

    /** The box's text without the dots. */
    private String plain() {
        String t = host.draft();
        if (t.endsWith(" " + DOTS)) return t.substring(0, t.length() - DOTS.length() - 1);
        if (t.endsWith(DOTS)) return t.substring(0, t.length() - DOTS.length());
        return t;
    }

    /** (a placeholder the span draws over; never sent: see {@link #plain()}) */
    static final String DOTS = "\u2022\u2022\u2022";
    private android.animation.ValueAnimator dotsAnim;
    private Dots dotsSpan;

    /** The dots' wave goes on while they show. */
    private void dots(boolean on) {
        if (!on) {
            if (dotsAnim != null) dotsAnim.cancel();
            dotsAnim = null;
            return;
        }
        final android.widget.EditText box = host.box();
        if (box == null || dotsAnim != null) return;
        dotsAnim = android.animation.ValueAnimator.ofFloat(0f, 1f);
        dotsAnim.setDuration(1300);
        dotsAnim.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        dotsAnim.setInterpolator(new android.view.animation.LinearInterpolator());
        dotsAnim.addUpdateListener(a -> {
            Dots.phase = (float) a.getAnimatedValue();
            // set again: the box keeps its text drawn (a plain invalidate doesn't draw the span again)
            android.text.Editable e = box.getText();
            int st = dotsSpan == null ? -1 : e.getSpanStart(dotsSpan);
            if (st >= 0) e.setSpan(dotsSpan, st, e.getSpanEnd(dotsSpan), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        });
        dotsAnim.start();
    }

    /** Three dots after the words, a soft wave of light running through them left to right. */
    private static final class Dots extends android.text.style.ReplacementSpan {
        static float phase;

        @Override
        public int getSize(android.graphics.Paint p, CharSequence text, int start, int end, android.graphics.Paint.FontMetricsInt fm) {
            if (fm != null) p.getFontMetricsInt(fm);
            return Math.round(p.getTextSize() * 0.95f);
        }

        @Override
        public void draw(android.graphics.Canvas c, CharSequence text, int start, int end, float x, int top, int y, int bottom,
                         android.graphics.Paint p) {
            float size = p.getTextSize(), r = size * 0.085f, step = size * 0.3f;
            float cy = y - r; // (low, on the line, like an ellipsis)
            int color = p.getColor(), alpha0 = p.getAlpha();
            android.graphics.Paint.Style style = p.getStyle();
            p.setStyle(android.graphics.Paint.Style.FILL);
            for (int i = 0; i < 3; i++) {
                float d = phase - i * 0.18f; // each a little after the one before
                d -= (float) Math.floor(d);
                float w = d < 0.5f ? (float) Math.pow(Math.sin(Math.PI * d * 2), 2) : 0; // smooth rise and fall
                p.setColor(color);
                p.setAlpha(Math.round(alpha0 * (0.28f + 0.6f * w)));
                c.drawCircle(x + r + i * step, cy, r, p); // (only the light changes, never the size)
            }
            p.setColor(color);
            p.setAlpha(alpha0);
            p.setStyle(style);
        }
    }

    /** A take's words are all in: once none is coming, what was waiting for them happens. */
    private void drain() {
        if (!active || anyPending()) return;
        if (sendWanted) {
            sendWanted = false;
            finish(SEND);
        } else if (closeWanted) {
            closeWanted = false;
            done();
        }
    }

    /** One take's listener (each recording of the queue has its own). */
    private final class Ear implements Voice.Listener {
        final Take t;

        Ear(Take t) {
            this.t = t;
        }

        private boolean mine() {
            return active && t.pending && takes.contains(t);
        }

        @Override
        public void onPartial(String text) {
            if (!mine()) return;
            t.words = text == null ? "" : text;
            if (t == live) partial = t.words;
            show(upTo(takes.size())); // the words show in the box itself, as heard
        }

        @Override
        public void onFinal(String text) {
            if (!mine()) return;
            Voice.takeInterrupted(); // (consumed: the queue doesn't need it)
            t.words = text == null ? "" : text.trim();
            settle(false, null);
        }

        @Override
        public void onEnd(String message) {
            if (!mine()) return;
            boolean silent = message != null && message.equals(host.context().getString(R.string.voice_didnt_catch));
            if (sendWanted && message != null && !silent) { // (nothing said in this take: sent without it, as before)
                // Send waits for these words and they failed: sent without them, with no error, the recording was
                // lost (issue #155). Not sent: the words shown so far stay in the box, the bar goes, the error shows
                sendWanted = false;
                closeWanted = true;
                host.toast(message);
            } else t.words = ""; // (as before: nothing heard)
            settle(true, message);
        }

        private void settle(boolean ended, String message) {
            t.pending = false;
            if (t == live) { // it ended by itself (screen off, panel closed, the length limit, an error)
                live = null;
                Voice.setHeld(false);
                if (ended && message != null) host.toast(message);
                closeWanted = true; // as before: the words stay in the box and the bar goes
            }
            show(upTo(takes.size()));
            drain();
        }

        @Override
        public void onLevel(float level) {
            if (t != live) return;
            speech.feed(level);
            loudest = Math.max(loudest, level);
            host.bar().level(level);
        }

        @Override
        public void onStatus(String status) {
            if (!active || paused || !takes.contains(t)) return;
            // the recording's own (starting...), or while Send waits, the last one's (writing...)
            if (t == live || (sendWanted && t == takes.get(takes.size() - 1))) host.bar().setState(status);
        }
    }

    // ------------------------------------------------------------------ Undo for the user's own changes to the text

    /**
     * One change made by hand while paused (Undo takes it back before the recording before it). Typing goes in one
     * step until a pause of {@link #EDIT_GAP} ms, a switch between typing and deleting, a change somewhere else in the
     * text, a paste, or a new recording.
     */
    private static final class Edit {
        final String before;
        final int selBefore, afterTakes;
        final boolean deleting;
        int at; // where the cursor is after it (the next keystroke there joins it)
        long last;

        Edit(String before, int selBefore, int afterTakes, boolean deleting) {
            this.before = before;
            this.selBefore = selBefore;
            this.afterTakes = afterTakes;
            this.deleting = deleting;
        }
    }

    private static final long EDIT_GAP = 1500;
    private final java.util.ArrayList<Edit> edits = new java.util.ArrayList<>();
    /** The box is being written by Buddy (words heard, Undo), not by the user. */
    private boolean self;
    private android.widget.EditText watched;
    private String beforeChange = "";
    private int selBeforeChange;

    /** Buddy's own writing in the box (not one of the user's changes). */
    private void put(String text) {
        self = true;
        try {
            keepPlace(() -> host.setDraft(text));
        } finally {
            self = false;
        }
    }

    // ------------------------------------------------------------------ reading back while talking

    /** The box follows the words as they come; scrolled up (to read), it stays there, with a button back down. */
    private boolean following = true;
    private android.widget.FrameLayout jumpButton;
    private android.animation.ValueAnimator jumpBounce;
    private long touchedAt;
    /** Going back down (its own scrolling isn't the user's). */
    private boolean gliding;

    /** New text in the box, without moving it when the user has scrolled up to read. */
    private void keepPlace(Runnable write) {
        android.widget.EditText box = host.box();
        android.text.Layout l = box == null ? null : box.getLayout();
        if (following || l == null) {
            write.run();
            return;
        }
        int y = box.getScrollY();
        int off = l.getOffsetForHorizontal(l.getLineForVertical(y), 0); // (the first line in sight: kept in sight)
        write.run();
        box.setSelection(Math.min(off, box.length()));
        box.scrollTo(0, y);
    }

    /** The user scrolled the box: up from the end, it stops following (the button shows); back at the end, it follows. */
    private void scrolled(android.widget.EditText box) {
        // the user's finger on the box (or its fling just after): not the box folding or unfolding while held
        if (self || gliding || !active || held || android.os.SystemClock.uptimeMillis() - touchedAt > 2000) return;
        boolean end = !box.canScrollVertically(1);
        if (end == following) return;
        following = end;
        jump(!end);
    }

    /** The round button with an arrow down, over the box's lower right corner. */
    private void jump(boolean show) {
        android.widget.EditText box = host.box();
        if (box == null || !(box.getRootView() instanceof android.widget.FrameLayout)) return;
        android.widget.FrameLayout root = (android.widget.FrameLayout) box.getRootView();
        float d = box.getResources().getDisplayMetrics().density;
        int size = Math.round(36 * d);
        if (jumpButton == null && show) {
            android.widget.FrameLayout b = new android.widget.FrameLayout(box.getContext());
            final android.widget.ImageView arrow = new android.widget.ImageView(box.getContext());
            arrow.setImageResource(R.drawable.ms_arrow_upward);
            arrow.setRotation(180);
            arrow.setImageTintList(android.content.res.ColorStateList.valueOf(Ui.TEXT));
            arrow.setScaleType(android.widget.ImageView.ScaleType.CENTER);
            b.addView(arrow, new android.widget.FrameLayout.LayoutParams(-1, -1));
            // a small bounce now and then (a ball dropping on the arrow's tip), then a rest
            final float amp = 2.5f * d;
            jumpBounce = android.animation.ValueAnimator.ofFloat(0f, 1f);
            jumpBounce.setDuration(1200);
            jumpBounce.setRepeatCount(android.animation.ValueAnimator.INFINITE);
            jumpBounce.setInterpolator(new android.view.animation.LinearInterpolator());
            jumpBounce.addUpdateListener(v -> {
                float t = (float) v.getAnimatedValue() / 0.55f; // (the bounce, then still until the next)
                float h = t < 1f ? 4 * t * (1 - t) : 0f;
                arrow.setTranslationY(h * amp);
            });
            b.setBackground(Ui.outlined(box.getContext(), Ui.CARD2, 18, Ui.OUTLINE, 1));
            b.setElevation(4 * d);
            b.setContentDescription(box.getContext().getString(R.string.voice_bar_to_end));
            b.setOnClickListener(v -> toEnd());
            jumpButton = b;
        }
        final android.widget.FrameLayout b = jumpButton;
        if (b == null) return;
        if (show && jumpBounce != null && !jumpBounce.isStarted()) jumpBounce.start();
        if (!show && jumpBounce != null) jumpBounce.cancel();
        if (show) {
            if (b.getParent() != root) {
                if (b.getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) b.getParent()).removeView(b);
                root.addView(b, new android.widget.FrameLayout.LayoutParams(size, size));
            }
            placeJump();
            b.animate().cancel();
            b.setAlpha(0f);
            b.setScaleX(0.6f);
            b.setScaleY(0.6f);
            b.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator()).withEndAction(null).start();
        } else if (b.getParent() != null) {
            b.animate().cancel();
            b.animate().alpha(0f).scaleX(0.6f).scaleY(0.6f).setDuration(160).withEndAction(() -> {
                if (b.getParent() instanceof android.view.ViewGroup && following) ((android.view.ViewGroup) b.getParent()).removeView(b);
            }).start();
        }
    }

    /** (it follows the box, which moves with the keyboard and the bar) */
    private void placeJump() {
        android.widget.EditText box = host.box();
        android.widget.FrameLayout b = jumpButton;
        if (box == null || b == null || b.getParent() == null) return;
        float d = box.getResources().getDisplayMetrics().density;
        int[] at = new int[2], r = new int[2];
        box.getLocationInWindow(at);
        ((View) b.getParent()).getLocationInWindow(r);
        int size = Math.round(36 * d);
        b.setX(at[0] - r[0] + box.getWidth() - size - 6 * d);
        b.setY(at[1] - r[1] + box.getHeight() - size - 4 * d);
    }

    /** The button: back down smoothly to the latest words, which it follows again. */
    private void toEnd() {
        final android.widget.EditText box = host.box();
        following = true;
        jump(false);
        if (box == null || box.getLayout() == null) return;
        int max = Math.max(0, box.getLayout().getHeight() + box.getTotalPaddingTop() + box.getTotalPaddingBottom() - box.getHeight());
        android.animation.ValueAnimator a = android.animation.ValueAnimator.ofInt(box.getScrollY(), max);
        a.setDuration(180);
        a.setInterpolator(new android.view.animation.DecelerateInterpolator(1.5f));
        a.addUpdateListener(v -> box.scrollTo(0, (int) v.getAnimatedValue()));
        gliding = true;
        a.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator an) {
                gliding = false;
                int st = dotsSpan == null ? -1 : box.getText().getSpanStart(dotsSpan);
                box.setSelection(st > 0 ? st - 1 : box.length()); // (the cursor at the end again: it follows)
            }
        });
        a.start();
    }

    private void refreshUndo() {
        host.bar().setUndo(takes.size() >= 2 || !edits.isEmpty());
        host.bar().setRedo(tracking() && !redos.isEmpty());
    }

    private boolean lastIsEdit() {
        return paused && !edits.isEmpty() && edits.get(edits.size() - 1).afterTakes == takes.size();
    }

    /** Changes count only while paused with every word in (otherwise the words coming rewrite the box). */
    private boolean tracking() {
        return active && paused && live == null && !anyPending() && end == null;
    }

    private void watchBox() {
        final android.widget.EditText box = host.box();
        if (box == null || box == watched) return;
        watched = box;
        box.setOnScrollChangeListener((v, x, y, ox, oy) -> scrolled(box));
        box.setOnTouchListener((v, e) -> { // (only the user's own scrolling counts, not the box folding while held)
            touchedAt = android.os.SystemClock.uptimeMillis();
            return false;
        });
        box.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                beforeChange = s.toString();
                selBeforeChange = box.getSelectionStart();
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int removed, int added) {
                if (self || !tracking() || (removed == 0 && added == 0)) return;
                long now = android.os.SystemClock.uptimeMillis();
                boolean deleting = added == 0;
                boolean typing = removed == 0 && added == 1, backspace = deleting && removed == 1;
                Edit e = edits.isEmpty() ? null : edits.get(edits.size() - 1);
                boolean joins = e != null && e.afterTakes == takes.size() && now - e.last < EDIT_GAP
                        && ((typing && !e.deleting && start == e.at) || (backspace && e.deleting && start + 1 == e.at));
                if (!joins) {
                    e = new Edit(beforeChange, selBeforeChange, takes.size(), deleting);
                    edits.add(e);
                }
                e.at = start + added;
                // a paste (or any change of more than one letter) is a step of its own
                e.last = typing || backspace ? now : 0;
                clearRedos(); // (a new change: what was undone stays undone)
                refreshUndo();
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
            }
        });
    }

    private final android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());
    private boolean boxLocked;

    /** While the bar is up: the box is locked while recording or Claude is writing, free once every word is in. */
    private final Runnable lockTick = new Runnable() {
        @Override
        public void run() {
            if (!active) {
                lockBox(false);
                return;
            }
            lockBox(!tracking() && !held);
            refreshDots();
            if (!following) placeJump();
            if (recordingNow() && ringing()) interrupt(); // a call coming in (even if refused): paused, Resume by hand
            else if (recordingNow() && MicRules.tooLong(recordingSince, android.os.SystemClock.uptimeMillis())) {
                interrupt(); // no pause ends it: after this long it pauses (the screen kept on and its audio kept)
                host.toast(host.context().getString(R.string.voice_bar_too_long, MicRules.HELD_MAX_MS / 60_000));
            }
            host.bar().setRedo(tracking() && !redos.isEmpty()); // (held: the keyboard stays, as before; the box is folded anyway)
            handler.postDelayed(this, 150);
        }
    };

    /** Recording now (any engine): not paused, nor waiting for the words of a Pause, a Send or a Delete. */
    private boolean recordingNow() {
        return active && (queue ? live != null : !paused && end == null);
    }

    /** The phone is ringing or in a call (no permission needed: the audio mode). */
    private boolean ringing() {
        android.media.AudioManager am = (android.media.AudioManager) host.context().getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return false;
        int m = am.getMode();
        return m == android.media.AudioManager.MODE_RINGTONE || m == android.media.AudioManager.MODE_IN_CALL
                || (m == android.media.AudioManager.MODE_IN_COMMUNICATION && !startedInCommunication);
    }

    /** (a voice app already in a call when the recording began doesn't count as a new call) */
    private boolean startedInCommunication;

    /**
     * Something took the user away (the screen left, the panel closed, a call): the recording
     * pauses as with Pause (its words still come), and the bar waits with Resume. False: no bar up.
     */
    boolean interrupt() {
        if (!active) return false;
        if (!parked) { // (in case the screen goes and the bar has to be shown again elsewhere)
            keptElapsed = host.bar().elapsed();
            keptWaves = host.bar().waveSnapshot();
        }
        if (binning) { // (slid away, the mic still falling into the bin: deleted now, as it would be once in)
            trash();
            return true;
        }
        if (held) { // (held down when it happened: as if locked, then paused)
            held = false;
            host.showRecording(true, false);
        }
        if (paused) return true;
        if (end != null) { // already ending (its words still coming): never a tap of its own, which would turn Resume on
            if (resumeWanted) { // (Resume tapped meanwhile: the user has gone, so it stays paused)
                resumeWanted = false;
                host.bar().paused(true);
            }
            return true;
        }
        if (queue) stopQ();
        else end(PAUSE, Voice::interruptListening);
        return true;
    }

    private long keptElapsed;
    private Object keptWaves;
    /** Its screen is gone and no other shows it yet (see park): its host has no views. */
    private boolean parked;

    Host host() {
        return host;
    }

    /**
     * The screen it was on is gone (back) and a new one shows the same chat: this paused
     * recording goes on there (its words still coming land in the new box).
     */
    void rehost(Host h) {
        host = h;
        parked = false;
        whenDone = null; // (set by the screen that was left; the new one keeps it, see ChatActivity.onDestroy)
        forgetViews();
    }

    /**
     * Its screen is gone and none shows this chat now: paused, it waits on h, a host without views (its words still
     * coming go to the box's text kept there), so the old screen isn't kept; rehost when a screen shows the chat again.
     */
    void park(Host h) {
        interrupt(); // (as the screen paused, normally done already)
        handler.removeCallbacks(lockTick); // (nothing to watch: no box, no bar, and it's paused)
        forgetViews();
        micView = null;
        parked = true;
        host = h;
    }

    /** The box, the dots and the button down that went with the old screen (or panel) are left to it. */
    private void forgetViews() {
        dots(false);
        if (jumpBounce != null) jumpBounce.cancel();
        if (jumpButton != null && jumpButton.getParent() instanceof android.view.ViewGroup) {
            ((android.view.ViewGroup) jumpButton.getParent()).removeView(jumpButton);
        }
        jumpButton = null;
        jumpBounce = null;
        following = true;
        watched = null;
        boxLocked = false;
    }

    /**
     * Its screen is gone for good (the bubble removed, the service ended): its own listening and the bar end; the
     * words in the box stay.
     */
    void close() {
        handler.removeCallbacks(lockTick);
        if (!active) {
            clearRedos();
            return;
        }
        boolean listeningMine = !queue && !paused; // (paused, the listening on now is someone else's)
        done(); // (Claude's queue: its own recordings cancelled there)
        if (listeningMine && Voice.engineListening()) Voice.stopListening(); // (its listener ignores it now: not active)
    }

    /** Once the new screen is built: the bar again, paused, with its time, waves, Undo and Redo. */
    void reshow() {
        if (!active) return;
        held = false;
        host.showRecording(true, false);
        host.bar().byHand();
        host.bar().paused(true);
        host.bar().restore(keptElapsed, keptWaves);
        if (!paused) interrupt(); // (normally paused or ending already: the time and waves taken from the bar as restored)
        host.bar().onClearAll(this::clearAll);
        host.bar().onRedo(this::redo);
        refreshUndo();
        watchBox();
        if (anyPending()) show(upTo(takes.size())); // (else the box as it was kept, the user's changes and all)
        handler.removeCallbacks(lockTick);
        lockTick.run();
    }

    /** Locked: no cursor, no keyboard, no changes; it still scrolls. */
    private void lockBox(boolean on) {
        android.widget.EditText box = host.box();
        if (box == null || on == boxLocked) return;
        boxLocked = on;
        box.setFocusable(!on);
        box.setFocusableInTouchMode(!on);
        box.setLongClickable(!on);
        box.setCursorVisible(!on);
        if (on) {
            box.clearFocus();
            android.view.inputmethod.InputMethodManager im = (android.view.inputmethod.InputMethodManager)
                    box.getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            if (im != null) im.hideSoftInputFromWindow(box.getWindowToken(), 0);
        }
    }

    /** What Undo took away, for Redo: the box (and the time and waves) as they were, and the change or recording. */
    private static final class Redo {
        Edit edit;
        Take take;
        String after;
        int sel;
        long elapsed;
        Object waves;
        /** A recording undone before its words came: its audio, written again on Redo. */
        MicServer.Capture audio;
    }

    /** Nothing to redo any more (kept audio forgotten). */
    private void clearRedos() {
        for (Redo r : redos) if (r.audio != null) r.audio.end();
        redos.clear();
    }

    private final java.util.ArrayList<Redo> redos = new java.util.ArrayList<>();

    private void keepForRedo(Edit e, Take t) {
        Redo r = new Redo();
        r.edit = e;
        r.take = t;
        r.after = plain();
        android.widget.EditText box = host.box();
        r.sel = box != null ? box.getSelectionStart() : r.after.length();
        r.elapsed = host.bar().elapsed();
        r.waves = host.bar().waveSnapshot();
        redos.add(r);
    }

    /** Redo: the last thing undone comes back (a change to the text, or a recording's words, time and waves). */
    private void redo() {
        if (!tracking() || redos.isEmpty()) return;
        Redo r = redos.remove(redos.size() - 1);
        if (r.edit != null) {
            r.edit.last = 0; // (typing next doesn't join it)
            edits.add(r.edit);
        } else if (r.audio != null) { // its words come now: written from the kept audio, the dots meanwhile
            Take t = r.take;
            takes.add(t);
            host.bar().restore(r.elapsed, r.waves);
            t.words = "";
            t.pending = true;
            t.ear = new Ear(t);
            String err = Voice.listen(host.context(), t.ear, true, r.audio);
            if (err != null) {
                t.pending = false;
                r.audio.end();
                host.toast(err);
            }
            show(upTo(takes.size()));
            refreshUndo();
            return;
        } else {
            takes.add(r.take);
            before = r.take.before != null ? r.take.before : before;
            host.bar().restore(r.elapsed, r.waves);
        }
        put(r.after);
        android.widget.EditText box = host.box();
        if (box != null) box.setSelection(Math.max(0, Math.min(r.sel, box.length())));
        refreshUndo();
    }

    private void undoEdit() {
        Edit e = edits.remove(edits.size() - 1);
        keepForRedo(e, null);
        put(e.before);
        android.widget.EditText box = host.box();
        if (box != null) box.setSelection(Math.max(0, Math.min(e.selBefore, box.length())));
        refreshUndo();
    }

    private static String join(String a, String b) {
        a = a == null ? "" : a.trim();
        b = b == null ? "" : b.trim();
        return a.isEmpty() ? b : b.isEmpty() ? a : a + " " + b;
    }

    private final Voice.Listener listener = new Voice.Listener() {
        @Override
        public void onPartial(String text) {
            if (!active || paused) return;
            partial = text == null ? "" : text;
            put(join(before, join(heard, text))); // the words show in the box itself, as heard
        }

        @Override
        public void onFinal(String text) {
            if (!active || paused) return;
            boolean interrupted = Voice.takeInterrupted(); // screen off, panel closed, chat left, the length limit
            String all = join(heard, text);
            if (end == null && !interrupted && Voice.endsByItself(host.context())) { // the phone's recognizer paused
                heard = all;
                partial = "";
                retries.reset(); // (it heard words: its failures start over)
                again();
                return;
            }
            if (end == null) end = DRAFT; // not the user's Send: never sent by itself (screen off, panel closed...)
            deliver(all);
        }

        @Override
        public void onEnd(String message) {
            if (!active || paused) return;
            boolean gaveUp = false;
            if (end == null && Voice.endsByItself(host.context())) { // the phone's recognizer: silence or a hiccup, on
                boolean silent = message != null && message.equals(host.context().getString(R.string.voice_didnt_catch));
                if (retries.again(silent, android.os.SystemClock.uptimeMillis() - runAt)) {
                    again();
                    return;
                }
                gaveUp = true; // it keeps failing: paused, never ended (the words stay; Resume tries again)
                end = PAUSE;
                host.bar().paused(true);
            }
            boolean byUser = end != null && !gaveUp; // (ended by the user with nothing heard: just closed, no error)
            // Send, and the engine failed on the last words (a network error, nothing back from the transcription):
            // the words shown went from the box and no error showed, so the recording was lost (issue #155). Now the
            // words shown so far stay in the box, not sent, and the error shows
            // (not the recognizer's "nothing heard" after a pause: what was heard before it is sent, as before)
            boolean silentEnd = message != null && message.equals(host.context().getString(R.string.voice_didnt_catch));
            boolean sendFailed = SEND.equals(end) && message != null && !silentEnd;
            if (end == null || sendFailed) end = DRAFT;
            if (message != null && (gaveUp || sendFailed || (heard.isEmpty() && !byUser))) host.toast(message);
            // cut off (other listening took the microphone, say the assistant button's): the words shown so far stay
            deliver(message == null || sendFailed ? join(heard, partial) : heard);
        }

        @Override
        public void onLevel(float level) {
            speech.feed(level);
            loudest = Math.max(loudest, level);
            host.bar().level(level);
        }

        @Override
        public void onStatus(String status) {
            if (!active || paused || PAUSE.equals(end)) return; // (pausing: it shows paused already)
            host.bar().setState(status);
        }
    };

    // ------------------------------------------------------------------ the composer's look

    /** While held, these give way (kept in place) to the slide hint beside them; then they come back. */
    static void composerHeld(boolean on, View... views) {
        for (View v : views) {
            if (v == null) continue;
            if (on && v.getVisibility() == View.VISIBLE) {
                v.setVisibility(View.INVISIBLE);
                v.setTag(R.id.voice_held_hidden, Boolean.TRUE);
            } else if (!on && v.getTag(R.id.voice_held_hidden) != null) {
                v.setTag(R.id.voice_held_hidden, null);
                v.setVisibility(View.VISIBLE);
            }
        }
    }

    /**
     * v hidden at once while recording (transparent first, so the row's fade-out shows nothing; INVISIBLE keeps the
     * row still under the thumb), shown again after if it may.
     */
    static void hideAtOnce(View v, boolean on, boolean may) {
        if (on) {
            v.setAlpha(0f);
            if (v.getVisibility() == View.VISIBLE) v.setVisibility(View.INVISIBLE);
        } else {
            v.setAlpha(1f);
            v.setVisibility(may ? View.VISIBLE : View.GONE);
        }
    }

    /**
     * The mic's and Send's symbol on the theme's colour: white in the light theme, black in the dark one, where that
     * reads well on the accent; else whichever does (see MicRules.symbolOn).
     */
    static int symbol() {
        return MicRules.symbolOn(Ui.ACCENT, Ui.DARK);
    }

    /** The idle mic: a circle the size of Send's, in the theme's colour. */
    static android.graphics.drawable.Drawable idleCircle() {
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
        d.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        d.setColor(Ui.ACCENT); // (the theme's colour, the mic on it as on Send)
        return d;
    }

    /**
     * Where the recording bar sits. Held: above the composer with no height of its own, so only the lock rises over
     * the messages (no panel over the text); otherwise under the composer's text, in place of its row of buttons.
     */
    static void place(VoiceBar bar, View composer, View composerRow, boolean on, boolean held) {
        android.view.ViewGroup parent = (android.view.ViewGroup) composer.getParent();
        android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                (android.widget.LinearLayout.LayoutParams) bar.getLayoutParams()); // (a copy: it may be the composer's)
        lp.height = on && held ? 0 : android.widget.LinearLayout.LayoutParams.WRAP_CONTENT;
        parent.removeView(bar);
        int at = parent.indexOfChild(composer);
        parent.addView(bar, on && held ? at : at + 1, lp);
        composerRow.setVisibility(on && !held ? View.GONE : View.VISIBLE);
        bar.setVisibility(on ? View.VISIBLE : View.GONE);
    }

    /** Send appears (or goes) with a quick, smooth fade and grow, and the row's buttons slide to make room. */
    static void animateRow(android.view.ViewGroup row) {
        android.animation.LayoutTransition t = new android.animation.LayoutTransition();
        t.setDuration(180);
        row.setLayoutTransition(t);
    }

    /**
     * The row as a dictation leaves it, at once. Its words go into the box and are often sent in the same moment, so Send
     * comes and goes (and live voice, which makes way for it in a chat with a team, goes and comes): with the row's
     * fades, one would still be leaving while the other comes in. The fades are back for what follows.
     */
    static void settleRow(android.view.ViewGroup row) {
        final android.animation.LayoutTransition t = row.getLayoutTransition();
        if (t == null) return; // (settled already in this moment)
        row.setLayoutTransition(null); // (this ends what still fades)
        row.post(() -> row.setLayoutTransition(t));
    }

    // ------------------------------------------------------------------ the mic's touch

    /** Tap and hold on this view (it keeps its OnClickListener for taps, which should call tap()). */
    @SuppressLint("ClickableViewAccessibility")
    void attach(final View mic) {
        micView = mic;
        final float density = mic.getResources().getDisplayMetrics().density;
        final float lockDist = VoiceBar.LOCK_THUMB * density, cancelDist = VoiceBar.CANCEL_DIST * density;
        final float[] down = new float[2];
        // holding: held and recording now; consumed: this touch started a hold, so its lift is no tap
        final boolean[] pressing = new boolean[1], holding = new boolean[1], consumed = new boolean[1],
                shrunk = new boolean[1], goingUp = new boolean[1];
        final Runnable hold = () -> {
            if (!pressing[0] || active || Voice.listening()) return;
            if (start(true)) {
                holding[0] = consumed[0] = true;
                host.bar().anchor(mic);
                mic.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                for (android.view.ViewParent p = mic.getParent(); p instanceof android.view.ViewGroup; p = p.getParent()) {
                    ((android.view.ViewGroup) p).setClipChildren(false); // (grown and rising, it was cut by its row
                    ((android.view.ViewGroup) p).setClipToPadding(false); //  and by the composer's padded box)
                    if (p == mic.getRootView()) break;
                }
                mic.animate().scaleX(HELD_SCALE).scaleY(HELD_SCALE).setDuration(320) // much bigger, slowly
                        .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
            }
        };
        mic.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    pressing[0] = true;
                    holding[0] = consumed[0] = shrunk[0] = goingUp[0] = false;
                    down[0] = e.getRawX();
                    down[1] = e.getRawY();
                    v.setPressed(true);
                    if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
                    v.postDelayed(hold, 220);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (holding[0] && held && active) {
                        float up = Math.max(0, Math.min(1, (down[1] - e.getRawY()) / lockDist));
                        // (toward the composer's start: left, or right in a right-to-left layout, the mic at the left)
                        boolean rtl = mic.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
                        float left = MicRules.towardCancel(down[0], e.getRawX(), cancelDist, rtl);
                        // one way at a time, as on WhatsApp; once going up it stays so (up and left locks, never deletes)
                        if (up < 0.05f) goingUp[0] = false;
                        else if (up >= left) goingUp[0] = true;
                        if (goingUp[0] || up >= left) left = 0; else up = 0;
                        host.bar().holdProgress(up, left);
                        // under the thumb: going up it shrinks away (gone as the lock closes); going left it stays big
                        mic.setTranslationX(MicRules.startward(rtl) * left * cancelDist);
                        mic.setTranslationY(-up * lockDist * 0.6f); // (a little under the thumb, so it shows)
                        if (up > 0) {
                            mic.animate().cancel();
                            mic.setScaleX(HELD_SCALE * (1 - up));
                            mic.setScaleY(HELD_SCALE * (1 - up));
                            shrunk[0] = true;
                        } else if (shrunk[0]) { // back down: big again (and the slow grow, if cut, goes on)
                            shrunk[0] = false;
                            mic.animate().scaleX(HELD_SCALE).scaleY(HELD_SCALE).setDuration(120).start();
                        }
                        if (left >= 1) { // slid away: the mic falls into the bin, then it's deleted
                            holding[0] = false;
                            bounceBack(mic); // (back with the composer's edge, springing, while the red one goes in the bin)
                            mic.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                            binning = true;
                            host.bar().binIt(() -> {
                                if (binning) trash(); // (not if it was deleted meanwhile: see interrupt)
                            });
                        } else if (up >= VoiceBar.LOCK_AT) { // locked: the lock snaps up, lights up and goes; Send
                            holding[0] = false;                       // takes the mic's place
                            held = false;
                            mic.animate().scaleX(0f).scaleY(0f).setDuration(80).start();
                            mic.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                            host.bar().lockIt(() -> {
                                if (active) {
                                    host.showRecording(true, false);
                                    host.bar().popSend();
                                }
                                mic.animate().cancel();
                                mic.setScaleX(1f); // (its row is hidden now: back to its place and size for later)
                                mic.setScaleY(1f);
                                mic.setTranslationX(0);
                                mic.setTranslationY(0);
                            });
                        }
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    pressing[0] = false;
                    v.setPressed(false);
                    v.removeCallbacks(hold);
                    if (holding[0]) {
                        holding[0] = false;
                        unpress(mic);
                        host.bar().springBack();
                        if (held && active) {
                            if (e.getEventTime() - e.getDownTime() < 1000) { // too short: dropped, and how it works
                                trash();
                                tip(mic, R.string.voice_bar_hold_hint);
                            } else { // let go while held: sent, as on WhatsApp
                                letGo = true;
                                send();
                            }
                        }
                    } else if (!consumed[0]) v.performClick(); // a tap (locked or slid away: nothing more)
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    pressing[0] = false;
                    v.setPressed(false);
                    v.removeCallbacks(hold);
                    if (holding[0]) {
                        holding[0] = false;
                        unpress(mic);
                        host.bar().springBack();
                        if (held && active) { // the gesture was taken away: keep the words, don't send
                            held = false; // (the bar with its buttons, as once locked: Resume, Send, Delete)
                            host.showRecording(true, false);
                            stop();
                        }
                    }
                    return true;
            }
            return false;
        });
    }

    /** The held mic: about twice its size, as on WhatsApp. */
    static final float HELD_SCALE = 2.05f;

    /** Deleted: back to its place and size with a couple of small bounces that die away. */
    private static void bounceBack(View mic) {
        mic.animate().scaleX(1f).scaleY(1f).translationX(0).translationY(0).setDuration(760)
                .setInterpolator(t -> (float) (1 - Math.exp(-7 * t) * Math.cos(4 * Math.PI * t))).start();
    }

    /** "Hold to record, release to send", a moment over the mic, as on WhatsApp (in the window's overlay). */
    private static void tip(View mic, int text) {
        if (!(mic.getRootView() instanceof android.view.ViewGroup)) return;
        final android.view.ViewGroup root = (android.view.ViewGroup) mic.getRootView();
        android.content.Context c = mic.getContext();
        float d = c.getResources().getDisplayMetrics().density;
        // (as on WhatsApp: slate grey with white letters in both themes, a little arrow pointing at the mic's centre)
        final android.widget.TextView t = Ui.text(c, c.getString(text), 15, 0xFFFFFFFF);
        t.setTypeface(Ui.sans(c, 500));
        final int arrow = Math.round(7 * d);
        t.setPadding(Math.round(16 * d), Math.round(10 * d), Math.round(16 * d), Math.round(10 * d) + arrow);
        t.setMaxWidth(root.getWidth() - Math.round(24 * d));
        t.measure(View.MeasureSpec.makeMeasureSpec(root.getWidth(), View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int[] m = new int[2], r = new int[2];
        ((View) mic.getParent()).getLocationOnScreen(m);
        root.getLocationOnScreen(r);
        float cx = m[0] - r[0] + mic.getLeft() + mic.getWidth() / 2f; // (the mic's centre)
        int right = Math.min(root.getWidth() - Math.round(8 * d), Math.round(cx + 22 * d));
        int bottom = m[1] - r[1] + mic.getTop() - Math.round(8 * d);
        int left = Math.max(Math.round(8 * d), right - t.getMeasuredWidth());
        t.layout(left, bottom - t.getMeasuredHeight(), left + t.getMeasuredWidth(), bottom);
        final float tip = cx - left, radius = 10 * d;
        t.setBackground(new android.graphics.drawable.Drawable() { // the box and its arrow
            final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            final android.graphics.Path path = new android.graphics.Path();

            @Override
            public void draw(android.graphics.Canvas cv) {
                android.graphics.Rect b = getBounds();
                p.setColor(0xFF4A5357);
                float boxBottom = b.bottom - arrow;
                cv.drawRoundRect(b.left, b.top, b.right, boxBottom, radius, radius, p);
                float x = Math.max(b.left + radius + arrow, Math.min(b.right - radius - arrow, b.left + tip));
                path.reset();
                path.moveTo(x - arrow, boxBottom - 1);
                path.lineTo(x + arrow, boxBottom - 1);
                path.lineTo(x, b.bottom);
                path.close();
                cv.drawPath(path, p);
            }

            @Override
            public void setAlpha(int a) {
            }

            @Override
            public void setColorFilter(android.graphics.ColorFilter f) {
            }

            @Override
            public int getOpacity() {
                return android.graphics.PixelFormat.TRANSLUCENT;
            }
        });
        t.setAlpha(0f);
        root.getOverlay().add(t);
        t.animate().alpha(1f).setDuration(150).withEndAction(() ->
                t.animate().alpha(0f).setStartDelay(1400).setDuration(220).withEndAction(() ->
                        root.getOverlay().remove(t)).start()).start();
    }

    /** Back to its place and size, springing. */
    private static void unpress(View mic) {
        mic.animate().scaleX(1f).scaleY(1f).translationX(0).translationY(0).setDuration(420)
                .setInterpolator(new android.view.animation.OvershootInterpolator(1.6f)).start();
    }

    /**
     * While the mic is held the text box folds away (kept, and focused: the keyboard stays), so the composer is one
     * row, level with the mic; then it comes back.
     */
    static void squash(final View box, boolean on) {
        if (box == null) return;
        Object anim = box.getTag(R.id.voice_squash_anim);
        if (anim instanceof android.animation.Animator) ((android.animation.Animator) anim).cancel();
        box.setTag(R.id.voice_squash_anim, null);
        final android.view.ViewGroup.LayoutParams lp = box.getLayoutParams();
        Object was = box.getTag(R.id.voice_squash);
        if (on && was == null && box.getHeight() > 0) {
            box.setTag(R.id.voice_squash, lp.height);
            android.animation.ValueAnimator a = android.animation.ValueAnimator.ofInt(box.getHeight(), 0);
            a.setDuration(160);
            a.addUpdateListener(v -> {
                lp.height = (int) v.getAnimatedValue();
                box.setLayoutParams(lp);
            });
            box.setTag(R.id.voice_squash_anim, a);
            a.start();
        } else if (!on && was != null) {
            box.setTag(R.id.voice_squash, null);
            lp.height = (Integer) was;
            box.setLayoutParams(lp);
        }
    }
}
