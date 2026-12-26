package app.buddy.assistant;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What llama.cpp's server is doing for the request it answers, worked out from two things it tells while it works: its
 * /slots answer (tokens taken from the last request, read, and written so far) and its log (how many tokens the request
 * has in all, and for how long it has read or written: /slots has none of these). Out comes the line the Buddy Engine
 * writes to its status file, so a model on either engine is drawn by the same code (see OnPhone.progress).
 *
 * The clock is the request's own, kept here. (Not the log's times: on a phone's NPU a read its server measured at 3.3 s
 * took 4.5 s by them.) Before, the seconds were the age of the log file, and began again at 0 with every line
 * the server logged, every three seconds (issue #194).
 *
 * No Android classes here: tools/slots-test.sh runs it on a computer.
 */
final class SlotProgress {
    /** One /slots answer (the server runs with a single slot). */
    static final class Slot {
        boolean working;
        long task = -1;
        /** The prompt's tokens the last request left in place, those read for this one, and the answer's so far. */
        int saved, read, written;
    }

    private static final Pattern WORKING = Pattern.compile("\"is_processing\"\\s*:\\s*(true|false)");
    private long task = -1;
    private int total, saved, read, written;
    private boolean working;
    /** On the caller's clock (ms): the request's start, its first written token, and when the counts last changed. */
    private long began, wrote, changed;
    private long looked;

    /** The answer's first slot, or null when it isn't one (an error, a server without /slots). */
    static Slot parse(String json) {
        if (json == null) return null;
        Matcher m = WORKING.matcher(json);
        if (!m.find()) return null;
        Slot s = new Slot();
        s.working = "true".equals(m.group(1));
        s.task = number(json, "id_task", -1);
        s.saved = (int) number(json, "n_prompt_tokens_cache", 0);
        s.read = (int) number(json, "n_prompt_tokens_processed", 0);
        s.written = (int) number(json, "n_decoded", 0);
        return s;
    }

    /** A sensor file's one line ("" when it can't be read): the kernel says 4096 bytes and gives five, so it is just read. */
    static String sensor(java.io.File f) {
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            byte[] b = new byte[64];
            int n = in.read(b);
            return n <= 0 ? "" : new String(b, 0, n, java.nio.charset.StandardCharsets.US_ASCII).trim();
        } catch (java.io.IOException e) {
            return "";
        }
    }

    private static long number(String json, String name, long none) {
        Matcher m = Pattern.compile("\"" + name + "\"\\s*:\\s*(-?\\d{1,18})").matcher(json);
        return m.find() ? Long.parseLong(m.group(1)) : none;
    }

    /**
     * A look at it. log: the end of the server's log (null: none); now: this caller's clock (ms), which stands still
     * while the server is halted (OnPhone.brake); halted: for how long it was in this request, which its log counts in.
     */
    synchronized void look(Slot s, String log, long now, long halted) {
        long before = looked;
        looked = now;
        if (s == null) return; // (no answer this time: what is known stays)
        if (!s.working || s.task < 0) {
            if (working) changed = now;
            working = false;
            return;
        }
        if (s.task != task || !working) {
            task = s.task;
            total = 0;
            began = between(before, now);
            wrote = 0;
            changed = now;
            saved = read = written = 0;
        }
        working = true;
        if (s.saved != saved || s.read != read || s.written != written) changed = now;
        if (s.written > 0 && wrote == 0) wrote = Math.max(began, between(before, now));
        saved = s.saved;
        read = s.read;
        written = s.written;
        if (log == null) return;
        String of = "\\| task " + task + " \\| ";
        Matcher m = Pattern.compile(of + "new prompt, .*task\\.n_tokens = (\\d{1,9})").matcher(log);
        while (m.find()) total = Integer.parseInt(m.group(1));
        // how long it has read or written, by the server itself (a line every batch after three seconds, and every three
        // seconds): it began at least that long ago, which is all there is to go by where a screen opened midway
        m = Pattern.compile(of + "prompt processing, .*, t = +([0-9.]{1,12}) s /").matcher(log);
        while (m.find()) began = Math.min(began, now - Math.max(0, (long) (1000 * Double.parseDouble(m.group(1))) - halted));
        if (wrote == 0) return;
        m = Pattern.compile(of + "n_gen = +(\\d{1,9}), tg = +([0-9.]{1,12}) t/s").matcher(log);
        while (m.find()) {
            double speed = Double.parseDouble(m.group(2));
            if (speed > 0) wrote = Math.min(wrote, now - Math.max(0, (long) (1000 * (Integer.parseInt(m.group(1)) - 1) / speed) - halted));
        }
        began = Math.min(began, wrote);
    }

    /** Something seen now and not at the look before happened in between: halfway (now, when there was none just before). */
    private static long between(long before, long now) {
        return before > 0 && now - before < 5000 ? (before + now) / 2 : now;
    }

    /** When the counts last changed (the caller's clock): a server that answers but gets nowhere stands still here. */
    synchronized long changed() {
        return changed;
    }

    /** Nothing is known any more (the server stopped, or another began). */
    synchronized void clear() {
        working = false;
        task = -1;
        changed = 0;
    }

    /**
     * As the Buddy Engine's status file has it: "reading <done> <total> <tokens/s> <seconds> <skin °C> 0 <saved> <prompt>",
     * "writing <tokens> <tokens/s> <seconds> <skin °C> 0 <saved> <prompt>" or "idle <skin °C> 0". (The 0: 1
     * while it is halted to cool.) Reading without its size known yet counts as idle: there is no share of it to show.
     */
    synchronized String line(long now, double skin, boolean paused) {
        String heat = String.format(Locale.US, "%.1f %d", skin, paused ? 1 : 0);
        if (!working) return "idle " + heat;
        if (written > 0) {
            double s = Math.max(0, changed - wrote) / 1000.0;
            double speed = written > 1 && s > 0 ? (written - 1) / s : 0; // (the first comes with the reading)
            return String.format(Locale.US, "writing %d %.2f %.1f %s %d %d", written, speed, Math.max(0, now - wrote) / 1000.0,
                    heat, saved, saved + read);
        }
        if (total <= 0) return "idle " + heat;
        double s = Math.max(0, changed - began) / 1000.0;
        return String.format(Locale.US, "reading %d %d %.2f %.1f %s %d %d", Math.min(total, saved + read), total,
                s >= 1 ? read / s : 0, // (in its first second, the start is too uncertain)
                Math.max(0, now - began) / 1000.0, heat, saved, total);
    }
}
