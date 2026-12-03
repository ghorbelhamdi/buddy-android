package app.buddy.assistant;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

/** Cases for SpeechPieces (Parakeet's pieces of a long dictation). Run by tools/pieces-test.sh; exits 1 when one fails. */
public final class SpeechPiecesTest {
    private static int failed, n;

    /** Speech: loud chunks with short dips between sounds (never 0.6 s of quiet), as words have. */
    static final float[] P = {0.6f, 0.65f, 0.5f, 0.1f};

    /**
     * A recording described as (seconds, level) stretches, level -1 being speech (P); each chunk's level comes `lag`
     * chunks after the chunk, and the audio is pulled `pull` bytes at a time.
     */
    private static List<byte[]> run(double[][] parts, int pull, int lag, ByteArrayOutputStream all) {
        SpeechPieces p = new SpeechPieces();
        List<byte[]> out = new ArrayList<>();
        List<Float> lv = new ArrayList<>();
        ByteArrayOutputStream audio = new ByteArrayOutputStream();
        int counter = 0;
        for (double[] part : parts) {
            int frames = (int) Math.round(part[0] * 25);
            for (int i = 0; i < frames; i++) {
                lv.add(part[1] < 0 ? P[i % P.length] : (float) part[1]);
                byte[] f = new byte[SpeechPieces.FRAME];
                for (int j = 0; j < f.length; j++) f[j] = (byte) (counter++ * 7);
                audio.write(f, 0, f.length);
            }
        }
        byte[] a = audio.toByteArray();
        all.write(a, 0, a.length);
        int fed = 0;
        for (int at = 0; at < a.length; at += pull) {
            int end = Math.min(a.length, at + pull);
            int have = Math.max(0, end / SpeechPieces.FRAME - lag);
            while (fed < Math.min(have, lv.size())) p.level(lv.get(fed++));
            p.add(java.util.Arrays.copyOfRange(a, at, end));
            byte[] piece = p.next();
            if (piece != null) out.add(piece);
        }
        while (fed < lv.size()) p.level(lv.get(fed++));
        byte[] piece;
        while ((piece = p.next()) != null) out.add(piece);
        byte[] rest = p.rest();
        if (rest != null) out.add(rest);
        return out;
    }

    private static void check(String name, boolean ok, String got) {
        n++;
        if (ok) System.out.println("ok   " + name);
        else {
            failed++;
            System.out.println("FAIL " + name + ": " + got);
        }
    }

    private static String secs(List<byte[]> pieces) {
        StringBuilder sb = new StringBuilder();
        for (byte[] b : pieces) sb.append(sb.length() > 0 ? " " : "").append(String.format(java.util.Locale.ROOT, "%.2f", b.length / 32000.0));
        return sb.toString();
    }

    /** The pieces, one after the other, are the whole recording: nothing lost, nothing twice. */
    private static boolean whole(List<byte[]> pieces, ByteArrayOutputStream all) {
        ByteArrayOutputStream joined = new ByteArrayOutputStream();
        for (byte[] b : pieces) joined.write(b, 0, b.length);
        byte[] j = joined.toByteArray(), a = all.toByteArray();
        if (j.length != a.length) return false;
        for (int i = 0; i < j.length; i++) if (j[i] != a[i]) return false;
        return true;
    }

    public static void main(String[] args) {
        double S = -1, Q = 0.1; // speaking, quiet
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        List<byte[]> p;

        p = run(new double[][]{{0.4, Q}, {9.6, S}, {1, Q}, {6, S}}, 3840, 0, all);
        check("a pause before 15 s doesn't cut", "17.00".equals(secs(p)) && whole(p, all), secs(p));

        all.reset();
        p = run(new double[][]{{0.4, Q}, {15.6, S}, {1, Q}, {6, S}}, 3840, 0, all);
        check("the first 0.6 s pause after 15 s closes the piece", "16.68 6.32".equals(secs(p)) && whole(p, all), secs(p));

        all.reset();
        p = run(new double[][]{{0.4, Q}, {15.6, S}, {0.4, Q}, {2, S}, {0.8, Q}, {3, S}}, 3200, 0, all);
        check("a shorter pause doesn't, the next one does (pulls across chunks)", "19.00 3.20".equals(secs(p)) && whole(p, all), secs(p));

        all.reset();
        p = run(new double[][]{{0.4, Q}, {26.4, S}, {1.6, 0.6}, {0.04, 0.2}, {12, 0.6}}, 3840, 0, all);
        check("no pause: cut at 30 s at the quietest moment of the last 3 s", "28.42 12.02".equals(secs(p)) && whole(p, all), secs(p));

        all.reset();
        p = run(new double[][]{{0.4, Q}, {70, S}}, 3840, 0, all);
        boolean sizes = p.size() == 3;
        for (int i = 0; sizes && i < 2; i++) sizes = p.get(i).length <= SpeechPieces.MAX && p.get(i).length > 29 * SpeechPieces.SECOND;
        check("talking on and on: pieces of just under 30 s", sizes && whole(p, all), secs(p));

        all.reset();
        p = run(new double[][]{{0.4, Q}, {15.6, S}, {1, Q}, {6, S}}, 3840, 3, all);
        check("levels that come a little late: the pause still closes the piece", "16.80 6.20".equals(secs(p)) && whole(p, all), secs(p));

        all.reset();
        p = run(new double[][]{{0.2, S}}, 3840, 0, all);
        check("0.2 s in all: nothing to turn into text", p.isEmpty(), secs(p));

        all.reset();
        p = run(new double[][]{{0.4, Q}, {3, S}}, 3840, 0, all);
        check("a short message is one piece", "3.40".equals(secs(p)) && whole(p, all), secs(p));

        all.reset();
        p = run(new double[][]{{0.4, Q}, {26.4, S}, {1.6, 0.6}, {0.04, 0.2}, {12, 0.6}}, 3200, 0, all);
        boolean even = true;
        for (byte[] b : p) even &= b.length % 2 == 0;
        check("pieces are whole samples", even && whole(p, all), secs(p));
        System.out.println(n + " cases, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
