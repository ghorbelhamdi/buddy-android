package app.buddy.assistant;

import java.util.regex.Pattern;

/**
 * Why an agent's last install failed, as Check Buddy shows it and "Report a bug" puts it in a public issue: the error as
 * it came, short, without what names this phone's folders or signs in somewhere. No Android here, so
 * tools/install-note-test.sh runs it on a computer.
 */
final class InstallNote {
    private InstallNote() {
    }

    static final int MAX = 300;

    /** This app's own folder on the phone, Buddy's Linux in it, and that Linux's home. */
    private static final Pattern APP = Pattern.compile("/data/(?:data|user(?:_de)?/\\d+)/[\\w.]+(?:/files(?:/linux(?:/alpine)?)?)?(?=[/\\s'\":,;)\\]]|$)"),
            HOME = Pattern.compile("(?<![\\w./~-])/root(?![\\w.-])");
    /** What signs in within an address: https://user:password@host, https://token@host. */
    private static final Pattern IN_URL = Pattern.compile("(?<=://)[^\\s/]+@");
    /** The same without its https:// ("proxy user:password@host"). */
    private static final Pattern BARE = Pattern.compile("(?<![^\\s'\"(<\\[=…])[^\\s/:@'\"(<=…]+:[^\\s/@]+@");
    /** ...and where the start of a long error was cut off in the middle of one. */
    private static final Pattern CUT = Pattern.compile("^…[^\\s/]*@");

    /** The error to keep: hidden parts first, so that cutting it never leaves half of one unseen. */
    static String of(String error) {
        String s = error == null ? "" : error.trim();
        s = CUT.matcher(s).replaceFirst("…");
        s = IN_URL.matcher(s).replaceAll("…@");
        s = BARE.matcher(s).replaceAll("…@");
        s = HOME.matcher(APP.matcher(s).replaceAll("~")).replaceAll("~");
        if (s.length() <= MAX + 1) return s; // (Account.tail's 300 with its "…" stay whole)
        int end = Character.isHighSurrogate(s.charAt(MAX - 1)) ? MAX - 1 : MAX;
        return s.substring(0, end) + "…";
    }
}
