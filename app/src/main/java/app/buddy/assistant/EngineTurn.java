package app.buddy.assistant;

import java.nio.charset.StandardCharsets;
import java.util.Collection;

/**
 * Whether a preload of the model on this phone (WarmUp) makes room for another model: the phone runs one at a time, and
 * a message on another model waited until the preload's had loaded, only to see it stopped. Plain rules, without
 * Android: tools/engineturn-test.sh runs them. OnPhone asks with its lock held where a model is stopped.
 *
 * waiting: the models that chats' runs are about to use, or whose requests wait for the engine now.
 */
final class EngineTurn {
    private EngineTurn() {
    }

    /**
     * A model being loaded is given up: only one loaded for a preload, once a chat waits for another model (or the user
     * stopped the preload: dropped), and never while a chat waits for this very model.
     */
    static boolean givesUpLoading(String model, boolean forPreload, boolean dropped, Collection<String> waiting) {
        return forPreload && !waiting.contains(model) && (dropped || !waiting.isEmpty());
    }

    /**
     * The loaded model is stopped at once for another: only while a preload's request is all it works on. answers: the
     * chats' requests with it now; requests: all of them, a preload's too.
     */
    static boolean stopsPreload(String loaded, String wanted, int answers, int requests, Collection<String> waiting) {
        return !loaded.isEmpty() && !loaded.equals(wanted) && answers == 0 && requests > 0 && !waiting.contains(loaded);
    }

    /**
     * The engine's log says that it has this port: "… listening on http://127.0.0.1:8772" (llama.cpp's server, once the
     * model is loaded; newer ones write localhost) or "… listening 127.0.0.1:8772" (the Buddy Engine). What answers on the
     * port before that is not it.
     */
    static boolean listens(String log, int port) {
        for (String line : log.split("\n"))
            if (line.contains(" listening ") && (line.trim().endsWith("127.0.0.1:" + port) || line.trim().endsWith("//localhost:" + port))) return true;
        return false;
    }

    // (llama.cpp's server says why a model doesn't load, or its chat template can't be used, and then goes on for more
    // than three lines about not having loaded it)
    private static final String[] WHY = {": error loading model: ", ": failed to initialize the context: ", ": chat template parsing error: ",
            "error while handling argument "}; // (its value for one of Buddy's options, and then that option's help)

    /** No line of a log is shown longer: an added model's chat template writes its own errors, at any length. */
    private static final int LINE = 1000;

    /** Why an engine didn't start: the last three lines of its log, and before them the one with the reason, if it has one. */
    static String why(String log) {
        String[] lines = log.trim().split("\n");
        int from = Math.max(0, lines.length - 3), at = -1, more = -1;
        for (int i = 0; i < from; i++) {
            // (a template that fails while it runs: the place comes first, on lines of its own, and what went wrong after it)
            if (at >= 0 && more < 0 && lines[at].trim().endsWith(":") && lines[i].startsWith("Error: ")) more = i;
            for (String w : WHY) if (lines[i].contains(w)) {
                at = i;
                more = -1;
            }
        }
        StringBuilder out = new StringBuilder();
        if (at >= 0) out.append(line(lines[at])).append(' ');
        if (more >= 0) out.append(line(lines[more])).append(' ');
        for (int i = from; i < lines.length; i++) out.append(line(lines[i])).append(' ');
        return out.toString().trim();
    }

    private static String line(String s) {
        s = s.trim();
        return s.length() <= LINE ? s : s.substring(0, LINE) + "…";
    }

    /** Why an engine ended in the middle of an answer, by its exit code (128 + the signal that ended it). */
    static String ended(int code, boolean heat) {
        if (heat) return "The model on this phone was stopped while it answered: the phone is too hot.";
        if (code == 128 + 9) return "The model on this phone was closed by Android while it answered (signal 9). That is mostly to free "
                + "memory: close other large apps, then go on.";
        return "The model on this phone stopped while it answered (" + (code > 128 ? "signal " + (code - 128) : "code " + code) + ").";
    }

    // ---- the Buddy Engine gives up on a request and goes on running: it tells its client only this, its log the reason

    static final String INTERRUPTED = "Generation interrupted";
    private static final String REASON = "generation failed: ";

    /** The latest reason in the end of its log ("" when there is none). */
    static String reason(String log) {
        int at = log.lastIndexOf(REASON);
        if (at < 0) return "";
        int from = at + REASON.length(), end = log.indexOf('\n', from);
        return log.substring(from, end < 0 ? log.length() : end).trim();
    }

    /** It paused for the heat and gave up, as the phone stayed hot. */
    static boolean stayedHot(String reason) {
        return reason.startsWith("thermal stop");
    }

    /** How many of these first n bytes are whole lines. */
    static int wholeLines(byte[] b, int n) {
        while (n > 0 && b[n - 1] != '\n') n--;
        return n;
    }

    /** Whole lines of its stream: the event that says only INTERRUPTED becomes what `event` gives (JSON). */
    static byte[] withReason(byte[] lines, java.util.function.Supplier<String> event) {
        String s = new String(lines, StandardCharsets.ISO_8859_1); // (byte for byte)
        if (!s.contains(INTERRUPTED)) return lines;
        StringBuilder out = new StringBuilder();
        for (int at = 0, end; at < s.length(); at = end) {
            end = s.indexOf('\n', at) + 1;
            if (end == 0) end = s.length();
            String line = s.substring(at, end);
            // (an answer's own words come in an event that begins otherwise)
            if (line.startsWith("data: {\"error\"") && line.contains(INTERRUPTED))
                line = "data: " + new String(event.get().getBytes(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1) + "\n";
            out.append(line);
        }
        return out.toString().getBytes(StandardCharsets.ISO_8859_1);
    }
}
