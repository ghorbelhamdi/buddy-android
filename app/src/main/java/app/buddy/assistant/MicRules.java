package app.buddy.assistant;

/**
 * The composer mic's plain rules (ManualMic): how long a recording by hand may go, when the phone's recognizer is
 * given up on, which way "slide to cancel" goes, and the colour of the mic's and Send's symbol. Plain Java
 * (tools/voice-test.sh runs it on a computer).
 */
final class MicRules {
    private MicRules() {
    }

    // ------------------------------------------------------------------ how long

    /**
     * A recording by hand goes this long at most, then it pauses (the words stay, Resume goes on): no pause ends it,
     * and meanwhile the screen is kept on and its audio kept.
     */
    static final long HELD_MAX_MS = 15 * 60_000L;

    /** The microphone's audio, 16 kHz 16-bit mono: bytes per second. */
    static final int BYTES_PER_SECOND = 32_000;

    /**
     * One capture keeps at most this much audio (a backstop: the pause above comes a minute before it): about 30 MB,
     * where nothing else bounded it (about 115 MB an hour).
     */
    static final long CAPTURE_MAX_BYTES = (HELD_MAX_MS / 1000 + 60) * BYTES_PER_SECOND;

    /** A recording started at startedAt (0: none) has gone on too long by now. */
    static boolean tooLong(long startedAt, long now) {
        return startedAt > 0 && now - startedAt >= HELD_MAX_MS;
    }

    // ------------------------------------------------------------------ Send

    /**
     * Whether the box goes out at Send. Let go of the held mic, only with words dictated: a hold with nothing said (a
     * long-press out of habit, 2.7.0's for the language) keeps what was typed, unsent. The bar's Send (a tap) sends
     * whatever the box has, or attachments. box: the box now; before: as it was when the bar came up.
     */
    static boolean sends(boolean letGo, String box, String before, boolean attachments) {
        String now = box == null ? "" : box.trim();
        if (letGo && now.equals(before == null ? "" : before.trim())) return false;
        return !now.isEmpty() || attachments;
    }

    // ------------------------------------------------------------------ the phone's recognizer, started again

    /** A run of the phone's recognizer that ended sooner than this with nothing heard failed, rather than heard quiet. */
    static final long QUICK_RUN_MS = 1500;
    /** Failed runs in a row it's started again after; the next one pauses the recording (the words stay). */
    static final int FAILS = 5;

    /**
     * The phone's recognizer ends by itself on a pause; the manual mic starts it again, since only the user ends a
     * dictation. Silence (however long the user thinks) is never a reason to stop; a run that fails (an error, or
     * ending at once) counts, and after {@link #FAILS} of them in a row it gives up. A run with words starts the count
     * over.
     */
    static final class Retries {
        private int fails;

        void reset() {
            fails = 0;
        }

        /**
         * A run ended without words after ranMs; silent: it ended as nothing heard (no match, no speech), not with an
         * error. True: start it again.
         */
        boolean again(boolean silent, long ranMs) {
            if (silent && ranMs >= QUICK_RUN_MS) {
                fails = 0;
                return true;
            }
            return ++fails <= FAILS;
        }
    }

    // ------------------------------------------------------------------ an engine that fails

    /**
     * On Off (no pause ends the listening) an engine failed with this message: whether the words shown so far go to the
     * message box, unsent. They can be minutes of talk by then. Without a message it was cancelled, words and all.
     */
    static boolean keepsWords(boolean off, String message, String heard) {
        return off && message != null && !heard.trim().isEmpty();
    }

    // ------------------------------------------------------------------ the microphone server

    /** MicServer's socket is opened again this long after it failed. */
    static final long REOPEN_MS = 2000;

    /**
     * Whether MicServer opens its socket again after it failed: only while a Terminal or a dictation still wants it
     * (never after stop or release), nobody has opened one meanwhile, and the start it belongs to is the latest one
     * (each start has its own number).
     */
    static boolean opensAgain(boolean wanted, boolean open, int start, int latest) {
        return wanted && !open && start == latest;
    }

    // ------------------------------------------------------------------ slide to cancel

    /**
     * Which way "slide to cancel" goes on the screen: toward the composer's start, left (-1) in a left-to-right
     * layout, right (+1) in a right-to-left one (Arabic), where the mic sits at the left edge.
     */
    static int startward(boolean rtl) {
        return rtl ? 1 : -1;
    }

    /** How far toward cancelling (0..1) a thumb at x has gone from downX, with dist the whole way. */
    static float towardCancel(float downX, float x, float dist, boolean rtl) {
        return Math.max(0, Math.min(1, (x - downX) * startward(rtl) / dist));
    }

    // ------------------------------------------------------------------ the symbol's colour

    static final int WHITE = 0xFFFFFFFF, BLACK = 0xFF000000;
    /** The app's dark ink on the accent (Ui.ON_ACCENT for a light accent), as before the manual mic. */
    static final int INK = 0xFF1A1714;
    /** Contrast the symbol needs on the accent (WCAG's for text; 3:1 would do for an icon). */
    static final double MIN_CONTRAST = 4.5;

    /**
     * The mic's and Send's symbol on the accent: white in the light theme and black in the dark one (as on
     * WhatsApp) where that reads well on this accent; otherwise whichever reads better, white or the dark ink. (White
     * on the light theme's Mint or Amber was 2.5:1 and 2.2:1.)
     */
    static int symbolOn(int accent, boolean dark) {
        int want = dark ? BLACK : WHITE, other = dark ? WHITE : INK;
        double c = contrast(want, accent);
        if (c >= MIN_CONTRAST) return want;
        return contrast(other, accent) > c ? other : want;
    }

    /** WCAG contrast ratio of two opaque colours (1..21). */
    static double contrast(int a, int b) {
        double la = luminance(a), lb = luminance(b);
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
    }

    /** WCAG relative luminance of an opaque colour (0..1). */
    static double luminance(int c) {
        return 0.2126 * channel((c >> 16) & 255) + 0.7152 * channel((c >> 8) & 255) + 0.0722 * channel(c & 255);
    }

    private static double channel(int v) {
        double s = v / 255.0;
        return s <= 0.04045 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
    }
}
