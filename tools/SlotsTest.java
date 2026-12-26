package app.buddy.assistant;

/**
 * SlotProgress on a computer: llama.cpp's /slots answers and its log, as its builds b12800 and b13583 write them, and the
 * status line that comes out (see tools/slots-test.sh).
 */
public class SlotsTest {
    private static int checks, failed;

    private static void eq(String what, Object want, Object got) {
        checks++;
        if (want.equals(got)) return;
        failed++;
        System.out.println("FAIL " + what + "\n  want " + want + "\n  got  " + got);
    }

    /** An answer of the server for its one slot (b12800 and b13583 give the same fields). */
    private static String slots(boolean working, int task, int tokens, int read, int saved, int written) {
        return "[{\"id\":0,\"n_ctx\":49152,\"speculative\":false,\"is_processing\":" + working + ",\"id_task\":" + task
                + ",\"n_prompt_tokens\":" + tokens + ",\"n_prompt_tokens_processed\":" + read + ",\"n_prompt_tokens_cache\":" + saved
                + ",\"params\":{\"seed\":4294967295,\"n_predict\":220,\"stream\":true},\"next_token\":[{\"has_next_token\":true,"
                + "\"has_new_line\":false,\"n_remain\":-1,\"n_decoded\":" + written + "}]}]";
    }

    private static SlotProgress.Slot at(boolean working, int task, int read, int saved, int written) {
        return SlotProgress.parse(slots(working, task, saved + read + written, read, saved, written));
    }

    public static void main(String[] a) {
        SlotProgress.Slot s = SlotProgress.parse(slots(true, 61, 1216, 9, 1200, 7));
        eq("parse", "true 61 1200 9 7", s.working + " " + s.task + " " + s.saved + " " + s.read + " " + s.written);
        s = SlotProgress.parse("[{\"id\":0,\"n_ctx\":49152,\"speculative\":false,\"is_processing\":false}]"); // (just started)
        eq("parse before any request", "false -1 0 0 0", s.working + " " + s.task + " " + s.saved + " " + s.read + " " + s.written);
        eq("not an answer", true, SlotProgress.parse("{\"error\":{\"code\":401,\"message\":\"Invalid API Key\"}}") == null);
        eq("no answer", true, SlotProgress.parse(null) == null);

        // lines as they are in the log (the counts and durations are the test's)
        String begin = "0.10.600.490 I slot launch_slot_: id  0 | task 7 | processing task, is_child = 0\n"
                + "0.10.600.512 I slot   operator(): id  0 | task 7 | new prompt, n_ctx_slot = 49152, n_keep = 0, task.n_tokens = 9000\n"
                + "0.10.600.521 I slot   operator(): id  0 | task 7 | cached n_tokens = 1000, memory_seq_rm [1000, end)\n";
        SlotProgress p = new SlotProgress();
        eq("nothing yet", "idle NaN 0", p.line(100_500, Double.NaN, false));
        p.look(at(false, -1, 0, 0, 0), "", 101_800, 0);
        p.look(at(true, 7, 0, 1000, 0), begin, 102_200, 0); // (so it began at about 102,000)
        eq("reading, nothing read", "reading 1000 9000 0.00 0.2 39.5 0 1000 9000", p.line(102_200, 39.5, false));
        p.look(at(true, 7, 512, 1000, 0), begin, 102_500, 0);
        eq("the first second has no speed", "reading 1512 9000 0.00 0.5 39.5 0 1000 9000", p.line(102_500, 39.5, false));
        p.look(at(true, 7, 2048, 1000, 0), begin, 104_000, 0);
        eq("reading", "reading 3048 9000 1024.00 2.0 39.5 0 1000 9000", p.line(104_000, 39.5, false));
        eq("between two looks the seconds go on, the speed stays", "reading 3048 9000 1024.00 2.5 39.5 0 1000 9000", p.line(104_500, 39.5, false));
        p.look(null, null, 105_000, 0); // (no answer: a long batch)
        eq("no answer keeps what is known", "reading 3048 9000 1024.00 3.0 39.5 0 1000 9000", p.line(105_000, 39.5, false));
        String reads = begin + "0.15.144.486 I slot print_timing: id  0 | task 7 | prompt processing, n_tokens =   4000, progress = 0.55, "
                + "t =   3.90 s / 1025.64 tokens per second\n";
        p.look(at(true, 7, 4000, 1000, 0), reads, 106_000, 0);
        eq("a shorter time in its log changes nothing", "reading 5000 9000 1000.00 4.0 39.5 0 1000 9000", p.line(106_000, 39.5, false));

        // writing: from between the last look without a word and the first with one
        p.look(at(true, 7, 8000, 1000, 0), reads, 109_500, 0);
        p.look(at(true, 7, 8000, 1000, 6), reads, 110_000, 0);
        eq("writing", "writing 6 20.00 0.3 40.0 0 1000 9000", p.line(110_000, 40, false));
        // issue #194: the seconds go on, and the speed stands, however often the log is written to
        for (int i = 1; i <= 20; i++) {
            String log = begin + String.format("0.%02d.000.000 I slot print_timing: id  0 | task 7 | n_gen = %6d, tg =  20.00 t/s, "
                    + "tg_3s =  20.10 t/s\n", 15 + 3 * i, 1 + 60 * i);
            p.look(at(true, 7, 8000, 1000, 1 + 60 * i), log, 109_750 + 3000L * i, 0);
        }
        eq("a minute on", "writing 1201 20.00 60.0 40.0 0 1000 9000", p.line(169_750, 40, false));
        // the request's first lines scrolled out of the log's end: what is known stays
        p.look(at(true, 7, 8000, 1000, 1221), "", 170_750, 0);
        eq("the start scrolled out", "writing 1221 20.00 61.0 40.0 0 1000 9000", p.line(170_750, 40, false));

        p.look(at(false, 7, 8000, 1000, 1300), begin, 171_000, 0);
        eq("done", "idle 40.0 0", p.line(171_000, 40, false));
        // the next request is another task: nothing of the one before is left in it
        p.look(at(true, 90, 0, 9900, 0), begin, 172_000, 0);
        eq("its size not logged yet", "idle 40.0 0", p.line(172_000, 40, false));
        p.look(at(true, 90, 0, 9900, 0), begin + begin.replace("task 7 ", "task 90 ").replace("9000", "10000"), 172_500, 0);
        eq("the next", "reading 9900 10000 0.00 1.0 40.0 0 9900 10000", p.line(172_500, 40, false));

        // a screen opened while it writes: the count starts there, until the server says for how long it has written
        p = new SlotProgress();
        p.look(at(true, 5, 800, 0, 400), "", 150_000, 0);
        eq("opened midway", "writing 400 0.00 0.0 NaN 0 0 800", p.line(150_000, Double.NaN, false));
        p.look(at(true, 5, 800, 0, 411), "0.50.000.000 I slot print_timing: id  0 | task 5 | n_gen =    401, tg =  20.00 t/s, tg_3s =  20.00 t/s\n", 150_500, 0);
        eq("opened midway, then its log", "writing 411 20.50 20.0 NaN 0 0 800", p.line(150_500, Double.NaN, false));
        // and while it reads
        p = new SlotProgress();
        p.look(at(true, 7, 4000, 1000, 0), reads, 150_000, 0);
        eq("opened while it reads", "reading 5000 9000 1025.64 3.9 NaN 0 1000 9000", p.line(150_000, Double.NaN, false));

        // halted for eight minutes on a hot phone: its log counts them in, the speed doesn't
        p = new SlotProgress();
        p.look(at(true, 7, 4000, 1000, 0), reads.replace("t =   3.90 s", "t = 483.90 s"), 150_000, 480_000);
        eq("halted while it read", "reading 5000 9000 1025.64 3.9 45.0 1 1000 9000", p.line(150_000, 45, true));
        p.look(at(true, 7, 8000, 1000, 101), "0.50.000.000 I slot print_timing: id  0 | task 7 | n_gen =    101, tg =   0.20 t/s, tg_3s =  20.00 t/s\n",
                160_000, 495_000);
        eq("halted while it wrote", "writing 101 20.00 5.0 45.0 0 1000 9000", p.line(160_000, 45, false));

        // standing still: the time of the last change, not of the last look
        p = new SlotProgress();
        p.look(at(true, 3, 10, 0, 5), "", 200_000, 0);
        p.look(at(true, 3, 10, 0, 5), "", 260_000, 0);
        eq("stands still", 200_000L, p.changed());
        p.clear();
        eq("cleared", "0 idle NaN 0", p.changed() + " " + p.line(260_000, Double.NaN, false));

        // (a kernel's file says 4096 bytes whatever it holds: reading "all of it" failed)
        java.io.File sys = new java.io.File("/sys/class/thermal/thermal_zone0/type");
        if (sys.canRead()) eq("a sensor file", true, !SlotProgress.sensor(sys).isEmpty());
        eq("no such sensor", "", SlotProgress.sensor(new java.io.File("/nope")));

        System.out.println("slots: " + checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
