package app.buddy.assistant;

/** See tools/lastspeed-test.sh. */
final class LastSpeedTest {
    private static int checks, failed;

    private static void near(String what, double got, double want) {
        checks++;
        if (Math.abs(got - want) <= 0.02 * Math.max(1, want)) return;
        failed++;
        System.out.println("FAILED " + what + ": " + got + " instead of " + want);
    }

    public static void main(String[] args) {
        String own = "launch_slot_local n_prompt=1003\nreused_tokens=0 source=none\n"
                + "prompt processing, n_tokens = 512, progress = 0.510469, t = 3.00 s / 170.00 tokens per second\n"
                + "prompt processing, n_tokens = 1003, progress = 1.000000, t = 5.59 s / 179.47 tokens per second\n"
                + "decode, n_tokens = 6, t = 0.20 s / 30.00 tokens per second\n"
                + "decode, n_tokens = 60, t = 2.00 s / 30.00 tokens per second\nrelease: local request\n";
        LastSpeed s = LastSpeed.none().after(own);
        near("own, writing", s.writing, 30);
        near("own, reading", s.reading, 179.47);
        // a short request after it: what it doesn't say stays
        String small = "launch_slot_local n_prompt=1042\nreused_tokens=1020 source=conversation\n"
                + "prompt processing, n_tokens = 1042, progress = 1.000000, t = 0.32 s / 69.82 tokens per second\n"
                + "decode, n_tokens = 3, t = 0.08 s / 26.53 tokens per second\n";
        s = s.after(own + small);
        near("short, writing stays", s.writing, 30);
        near("short, reading stays", s.reading, 179.47);
        // pauses for the heat don't count
        String hot = "launch_slot_local n_prompt=469\nreused_tokens=374 source=system\nthermal pause: cooling before continuing\n"
                + "thermal resume skin_c=50.0 status=-1 after 16 s\n"
                + "prompt processing, n_tokens = 469, progress = 1.000000, t = 21.84 s / 4.35 tokens per second\n"
                + "decode, n_tokens = 50, t = 2.00 s / 25.00 tokens per second\nthermal pause: cooling before continuing\n"
                + "thermal resume skin_c=49.9 status=-1 after 7 s\ndecode, n_tokens = 100, t = 11.00 s / 9.09 tokens per second\n";
        near("a pause while writing", s.after(hot).writing, 25);
        near("a pause while reading, few tokens", s.after(hot).reading, 179.47);
        near("nearly only a pause", LastSpeed.none().after("launch_slot_local\nprompt processing, n_tokens = 9, progress = 1.000000, t = 0.10 s / 90.00 tokens per second\n"
                + "thermal resume skin_c=49.9 status=-1 after 7 s\ndecode, n_tokens = 20, t = 7.30 s / 2.74 tokens per second\n").writing, 0);
        String theirs = "0.25.281.861 I slot launch_slot_: id  0 | task 0 | processing task, is_child = 0\n"
                + "0.38.141.652 I slot print_timing: id  0 | task 0 | prompt eval time =   10749.73 ms /   242 tokens (   44.42 ms per token,    22.51 tokens per second)\n"
                + "0.38.141.729 I slot print_timing: id  0 | task 0 |        eval time =    2108.77 ms /    16 tokens (  140.58 ms per token,     7.11 tokens per second)\n"
                + "0.38.141.731 I slot print_timing: id  0 | task 0 |       total time =   12858.50 ms /   158 tokens\n";
        s = LastSpeed.none().after(theirs);
        near("llama.cpp, writing", s.writing, 7.59);
        near("llama.cpp, reading", s.reading, 22.51);
        near("kept", LastSpeed.kept(s.keep()).reading, s.reading);
        near("nothing kept", LastSpeed.kept("").writing, 0);
        near("no log", s.after("").writing, 7.59);
        System.out.println("last speed: " + checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
