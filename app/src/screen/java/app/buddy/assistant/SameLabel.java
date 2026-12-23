package app.buddy.assistant;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Whether a button still reads the same after the user answered a card about it (see ScreenGuard.sameButton). Every
 * number counts: with another amount, price or count it is another button. Only a time may differ, and only by as much
 * as the wait was long: the seconds of a countdown ("Resend in 29 s") or a clock ("0:29", "12:31"). A number without
 * its unit is never taken for a time ("Skip in 5" reads like "Pay in 5"), nor are minutes, which are as often what is
 * paid for. Plain Java, no Android: checked on a computer by tools/same-label-test.sh.
 */
final class SameLabel {
    private SameLabel() {
    }

    /**
     * A clock, or seconds with their word in the languages Buddy speaks. Not "sek", which is also how kronor are
     * written. No match inside a longer number, or right after a currency sign.
     */
    private static final Pattern TIME = Pattern.compile("(?<![\\p{Nd}.,:\uff1a\\p{Sc}])(?:"
            + "(\\p{Nd}{1,2})[:\uff1a](\\p{Nd}{2})(?:[:\uff1a](\\p{Nd}{2}))?(?![\\p{Nd}:\uff1a]|[.,]\\p{Nd})"
            + "|(\\p{Nd}{1,3})[ \u00a0\u202f]?(?:秒|초|(?:s|secs?|[Ss]econd\\p{L}{0,2}|[Ss]ekund\\p{L}{0,2}|[Ss]egundos?|seg"
            + "|с|сек|[Сс]екунд\\p{L}{0,2}|saniye|sn|detik|giây|सेकंड|सेकेंड|सेकेन्ड|ثانية|ثوان)(?![\\p{L}\\p{M}\\p{Nd}\\p{Sc}])))");

    /** How far, in seconds, a time may be from what the wait makes of it: both are rounded, and a screen runs late. */
    private static final int SLACK = 2;

    /** was, now: what the button said before the card and says after it (null: no button there); waitedMs: the time between. */
    static boolean same(String was, String now, long waitedMs) {
        if (was == null || now == null) return was == null && now == null;
        if (was.equals(now)) return true;
        List<long[]> before = new ArrayList<>(), after = new ArrayList<>();
        // the same words and numbers around the same count of times
        if (!withoutTimes(was, before).equals(withoutTimes(now, after))) return false;
        long waited = Math.round(waitedMs / 1000.0);
        for (int i = 0; i < before.size(); i++) if (!ranOn(before.get(i), after.get(i), waited)) return false;
        return true;
    }

    /** The label with a mark in place of each time, whose value and count of parts ("0:29": 2) go to times. */
    private static String withoutTimes(String label, List<long[]> times) {
        Matcher m = TIME.matcher(label);
        StringBuilder rest = new StringBuilder();
        int end = 0;
        while (m.find()) {
            rest.append(label, end, m.start()).append('\0');
            end = m.end();
            if (m.group(4) != null) {
                times.add(new long[]{number(m.group(4)), 1});
                continue;
            }
            long v = number(m.group(1)) * 60L + number(m.group(2));
            times.add(m.group(3) == null ? new long[]{v, 2} : new long[]{v * 60 + number(m.group(3)), 3});
        }
        return rest.append(label, end, label.length()).toString();
    }

    /** Did this time stand still, or go up or down as long as the wait was? */
    private static boolean ranOn(long[] was, long[] now, long waited) {
        long moved = now[0] - was[0];
        if (moved == 0 || Math.abs(Math.abs(moved) - waited) <= SLACK) return true;
        // hours and minutes: the time of day, which goes up once the minute is over
        return was[1] == 2 && now[1] == 2 && moved > 0 && Math.abs(moved * 60 - waited) < 60 + SLACK;
    }

    /** The value of a few digits in any script (Integer.parseInt fails on those beyond 16 bits). */
    private static int number(String digits) {
        int v = 0;
        for (int i = 0; i < digits.length(); i += Character.charCount(digits.codePointAt(i))) {
            v = v * 10 + Character.digit(digits.codePointAt(i), 10);
        }
        return v;
    }

    /** Is there a number in it, in any script ("50", "٥٠", "½")? */
    static boolean hasNumber(CharSequence s) {
        for (int i = 0; s != null && i < s.length(); i += Character.charCount(Character.codePointAt(s, i))) {
            int t = Character.getType(Character.codePointAt(s, i));
            if (t == Character.DECIMAL_DIGIT_NUMBER || t == Character.LETTER_NUMBER || t == Character.OTHER_NUMBER) return true;
        }
        return false;
    }
}
