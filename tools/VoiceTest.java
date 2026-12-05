package app.buddy.assistant;

/** Cases for EndOfSpeech and ClaudePrompt (issue #118). Run by tools/voice-test.sh; exits 1 when one fails. */
public final class VoiceTest {
    private static int failed, n;
    private static final int FRAME_MS = 40;

    /**
     * When listening ends (ms from its start), for a recording described as (seconds, level) stretches at one level
     * every 40 ms; -1 when it's still listening at the end.
     */
    private static long endsAt(long pauseMs, double[][] parts) {
        EndOfSpeech e = new EndOfSpeech(pauseMs, 0);
        long now = 0;
        for (double[] part : parts) {
            int frames = (int) Math.round(part[0] * 1000 / FRAME_MS);
            for (int i = 0; i < frames; i++) {
                now += FRAME_MS;
                if (e.feed((float) part[1], now)) return now;
            }
        }
        return -1;
    }

    private static void near(String what, long got, long want) {
        n++;
        if (Math.abs(got - want) <= 3 * FRAME_MS) return;
        failed++;
        System.out.println("FAIL " + what + ": ended at " + got + " ms, expected about " + want);
    }

    private static void same(String what, String got, String want) {
        n++;
        if (want.equals(got)) return;
        failed++;
        System.out.println("FAIL " + what + ": \"" + got + "\", expected \"" + want + "\"");
    }

    private static String screen(String... promptLines) {
        StringBuilder sb = new StringBuilder(" Claude Code\n\n────────────────────\n");
        for (String l : promptLines) sb.append(l).append('\n');
        return sb.append("────────────────────\n  listening…\n").toString();
    }

    public static void main(String[] a) {
        double quiet = 0.05, speech = 0.6;

        // the pause is the chosen one: 3 s, 1 s, and 1.8 s on Auto
        near("3 s pause", endsAt(3000, new double[][]{{0.5, quiet}, {2, speech}, {10, quiet}}), 2500 + 3000);
        near("1 s pause", endsAt(1000, new double[][]{{0.5, quiet}, {2, speech}, {10, quiet}}), 2500 + 1000);
        near("Auto", endsAt(0, new double[][]{{0.5, quiet}, {2, speech}, {10, quiet}}), 2500 + 1800);
        // a 2 s breath in mid-sentence doesn't end a 3 s pause
        near("mid-sentence pause", endsAt(3000, new double[][]{{0.5, quiet}, {2, speech}, {2, quiet}, {2, speech}, {10, quiet}}),
                6500 + 3000);

        // one loud level at 0.2 s (a knock, a click) isn't speech: nothing said, so it waits the 8 s out
        near("knock, then nothing said", endsAt(3000, new double[][]{{0.2, quiet}, {0.04, 0.30}, {20, quiet}}), 8000);
        near("knock on Auto", endsAt(0, new double[][]{{0.2, quiet}, {0.04, 0.30}, {20, quiet}}), 8000);
        // ... nor does it start the pause before the user speaks: 5 s of thinking, then a sentence
        near("knock, then speech after 5 s", endsAt(3000, new double[][]{{0.2, quiet}, {0.04, 0.30}, {5, quiet}, {2, speech}, {10, quiet}}),
                7240 + 3000);
        // a knock that falls across two levels
        near("knock across two levels", endsAt(3000, new double[][]{{0.2, quiet}, {0.08, 0.30}, {20, quiet}}), 8000);
        // three loud levels in a row are speech
        near("a short word", endsAt(1000, new double[][]{{0.5, quiet}, {0.12, speech}, {10, quiet}}), 620 + 1000);
        // with noise around, speech over it still ends at the pause
        near("noise around", endsAt(2000, new double[][]{{1, 0.35}, {2, 0.75}, {10, 0.35}}), 3000 + 2000);

        // Claude Code's prompt: the loudness mark it draws at the cursor while recording is not a word
        same("only the mark", ClaudePrompt.text(screen("❯ ▁")), "");
        same("a loud mark", ClaudePrompt.text(screen("❯ █")), "");
        same("words and the mark", ClaudePrompt.text(screen("❯ check the weather▃")), "check the weather");
        same("the same words, another mark", ClaudePrompt.text(screen("❯ check the weather ▇")), "check the weather");
        same("words on two lines", ClaudePrompt.text(screen("❯ check the weather in", "  Rome tomorrow▂")), "check the weather in Rome tomorrow");
        same("words alone", ClaudePrompt.text(screen("❯ check the weather")), "check the weather");
        same("empty prompt", ClaudePrompt.text(screen("❯ ")), "");
        same("no prompt", ClaudePrompt.text("starting…\n"), "");
        same("status line", ClaudePrompt.text(screen("❯ keep holding…")), "");
        // a long text scrolls the box, its ❯ line hidden: the command above isn't the words (#122)
        same("long text, box scrolled", ClaudePrompt.text(" Claude Code\n\n❯ /voice hold\n  ⎿  Turned on voice mode (hold).\n\n"
                + "─── ↑ 1 more ───────\n  of the weather in\n  Rome tomorrow\n────────────────────\n  listening…\n"),
                "of the weather in Rome tomorrow");
        same("the command above, box below", ClaudePrompt.text(" Claude Code\n\n❯ /voice hold\n  ⎿  Turned on voice mode (hold).\n\n"
                + "────────────────────\n❯ check the weather\n────────────────────\n  listening…\n"), "check the weather");

        System.out.println(n + " cases, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
