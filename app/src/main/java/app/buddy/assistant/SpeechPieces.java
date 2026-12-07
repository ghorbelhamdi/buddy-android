package app.buddy.assistant;

/**
 * Cuts a long dictation into pieces for Parakeet, which turns each piece into text while the user goes on talking:
 * its memory and its wait grow with the length of what it gets in one go. A piece closes at the first pause of 0.6 s
 * once it's 15 s long, or at 30 s at the quietest moment of its last 3 s (the rest starts the next piece).
 *
 * The audio is MicServer's capture (16 kHz, 16-bit mono) as it's pulled; the loudness of each 40 ms chunk comes from
 * MicServer's levels, on the capture thread, so chunk i is bytes i×1280 to (i+1)×1280 of the capture. A pause counts
 * from the latest chunks whose level has come (it comes just after the chunk). Plain Java (tools/pieces-test.sh runs
 * it on a computer).
 */
final class SpeechPieces {
    static final int FRAME = 1280, SECOND = 32000;
    static final int MIN = 15 * SECOND, MAX = 30 * SECOND, LOOK = 3 * SECOND;
    /** 0.6 s of quiet chunks. */
    static final int PAUSE = 15;
    /** Under 0.3 s at the end: too short to hold a word. */
    static final int LEAST = SECOND * 3 / 10;

    private float floor = -1;
    private float[] levels = new float[1024];
    private boolean[] quiet = new boolean[1024];
    private int frames;
    private byte[] buf = new byte[MAX + LOOK];
    private int len;
    /** Where buf starts in the capture (bytes). */
    private long base;

    /** The next chunk's loudness (0..1). Quiet as EndOfSpeech has it: near the room's noise. */
    synchronized void level(float v) {
        floor = floor < 0 || v < floor ? v : floor + (v - floor) * 0.003f;
        if (frames == levels.length) {
            levels = java.util.Arrays.copyOf(levels, frames * 2);
            quiet = java.util.Arrays.copyOf(quiet, frames * 2);
        }
        levels[frames] = v;
        quiet[frames++] = v < floor + 0.10f;
    }

    /** Captured audio, in order. */
    synchronized void add(byte[] b) {
        if (len + b.length > buf.length) buf = java.util.Arrays.copyOf(buf, Math.max(buf.length * 2, len + b.length));
        System.arraycopy(b, 0, buf, len, b.length);
        len += b.length;
    }

    /** A piece to turn into text now, or null while the current one goes on. */
    synchronized byte[] next() {
        long end = base + len;
        int full = (int) (end / FRAME); // chunks wholly in, from the capture's start
        int known = Math.min(full, frames); // ... and with their loudness
        if (len >= MIN) {
            int from = known - PAUSE;
            boolean paused = from >= 0 && (long) from * FRAME >= base;
            for (int i = Math.max(from, 0); paused && i < known; i++) paused = quiet[i];
            if (paused) return take(len);
        }
        if (len >= MAX) {
            int lo = (int) Math.max((end - LOOK + FRAME - 1) / FRAME, (base + FRAME - 1) / FRAME);
            int hi = known;
            int best = -1;
            for (int i = lo; i < hi; i++) if (best < 0 || levels[i] <= levels[best]) best = i;
            // in the middle of that chunk; at the end when no level has come for the last 3 s
            return take(best < 0 ? len : (int) ((long) best * FRAME + FRAME / 2 - base) & ~1);
        }
        return null;
    }

    /** The last piece, once the recording has ended, or null when what's left is too short to hold a word. */
    synchronized byte[] rest() {
        if (len < LEAST) return null;
        return take(len);
    }

    /** How much of the current piece there is (bytes). */
    synchronized int pending() {
        return len;
    }

    private byte[] take(int n) {
        byte[] out = java.util.Arrays.copyOf(buf, n);
        System.arraycopy(buf, n, buf, 0, len - n);
        len -= n;
        base += n;
        return out;
    }
}
