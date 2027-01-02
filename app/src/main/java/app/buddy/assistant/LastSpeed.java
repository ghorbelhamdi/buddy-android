package app.buddy.assistant;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * How fast a model on this phone last wrote and read, from the end of its server's log: the Buddy Engine's or llama.cpp's,
 * once a request is through. Kept per model as "<writing> <reading>" (tokens a second, 0: not known).
 *
 * No Android classes here: tools/lastspeed-test.sh runs it on a computer.
 */
final class LastSpeed {
    /** Fewer tokens than these say little about the speed: the one measured before stays. */
    static final int WRITTEN = 16, READ = 200;

    final double writing, reading;

    private LastSpeed(double writing, double reading) {
        this.writing = writing;
        this.reading = reading;
    }

    private static final String N = "([0-9]{1,9})", X = "([0-9]{1,9}(?:\\.[0-9]{1,6})?)";
    private static final Pattern
            OWN_READ = Pattern.compile("prompt processing, n_tokens = [0-9]+, progress = [0-9.]+, t = +" + X + " s / +" + X + " tokens per second"),
            OWN_WROTE = Pattern.compile("decode, n_tokens = +" + N + ", t = +" + X + " s / "),
            PAUSE = Pattern.compile("thermal resume .*after +" + X + " s"),
            THEIR_READ = Pattern.compile("prompt eval time = +" + X + " ms / +" + N + " tokens"),
            THEIR_WROTE = Pattern.compile("\\|\\s+eval time = +" + X + " ms / +" + N + " (?:tokens|runs)");

    static LastSpeed none() {
        return new LastSpeed(0, 0);
    }

    static LastSpeed kept(String s) {
        try {
            String[] w = s.split(" ");
            return new LastSpeed(Double.parseDouble(w[0]), Double.parseDouble(w[1]));
        } catch (RuntimeException e) { // (nothing kept yet)
            return none();
        }
    }

    String keep() {
        return String.format(Locale.US, "%.2f %.2f", writing, reading);
    }

    /** What the log's last request says, and for what it doesn't say, what was known before. */
    LastSpeed after(String log) {
        String last = log.substring(Math.max(0, log.lastIndexOf("launch_slot")));
        double wrote = 0, read = 0;
        // the Buddy Engine's: its times hold the pauses for the heat too, which the speed shown live leaves out
        Matcher m = OWN_READ.matcher(last);
        int from = 0;
        double seconds = 0, tokens = 0;
        while (m.find()) {
            seconds = Double.parseDouble(m.group(1));
            tokens = seconds * Double.parseDouble(m.group(2));
            from = m.end();
        }
        if (tokens >= READ) read = rate(tokens, seconds, last.substring(0, from));
        m = OWN_WROTE.matcher(last);
        int to = 0;
        seconds = tokens = 0;
        while (m.find()) {
            tokens = Integer.parseInt(m.group(1));
            seconds = Double.parseDouble(m.group(2));
            to = m.end();
        }
        if (tokens >= WRITTEN && to > from) wrote = rate(tokens, seconds, last.substring(from, to));
        // llama.cpp's
        m = THEIR_READ.matcher(last);
        while (m.find()) if (Integer.parseInt(m.group(2)) >= READ) read = per(Integer.parseInt(m.group(2)), Double.parseDouble(m.group(1)) / 1000);
        m = THEIR_WROTE.matcher(last);
        while (m.find()) if (Integer.parseInt(m.group(2)) >= WRITTEN) wrote = per(Integer.parseInt(m.group(2)), Double.parseDouble(m.group(1)) / 1000);
        return new LastSpeed(wrote > 0 ? wrote : writing, read > 0 ? read : reading);
    }

    private static double rate(double tokens, double seconds, String part) {
        double paused = 0;
        Matcher m = PAUSE.matcher(part);
        while (m.find()) paused += Double.parseDouble(m.group(1));
        // (pauses are logged in whole seconds: where they are nearly all of it, what is left says nothing)
        return seconds - paused < Math.max(0.5, seconds / 10) ? 0 : per(tokens, seconds - paused);
    }

    private static double per(double tokens, double seconds) {
        return seconds > 0 ? tokens / seconds : 0;
    }
}
