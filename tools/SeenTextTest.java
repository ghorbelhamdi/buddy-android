package app.buddy.assistant;

/** Run by tools/seen-text-test.sh. */
public final class SeenTextTest {
    private static int checks, failed;

    private static void is(String what, String got, String want) {
        checks++;
        if (want.equals(got)) return;
        failed++;
        System.out.println("FAIL " + what + ": " + show(got) + " instead of " + show(want));
    }

    private static String show(String s) {
        if (s == null) return "null";
        StringBuilder b = new StringBuilder();
        s.codePoints().forEach(c -> b.append(c < 0x7f && c >= 0x20 ? new String(Character.toChars(c)) : String.format("<%X>", c)));
        return b.toString();
    }

    /** The same on a card, in a button's name and, but for the frame that keeps its direction, in a command. */
    private static void stays(String what, String s) {
        is(what, SeenText.of(s), s);
        is(what + ", command", SeenText.command(s, false).replaceAll("[\u2066\u2069]", ""), s);
        is(what + ", label", SeenText.label(s), s);
    }

    public static void main(String[] a) {
        stays("Latin", "Tap “Größe: 3 €”, naïve cœur");
        stays("Arabic", "أرسل «السَّلامُ عليكم، ١٢٣» إلى سارة؟");
        stays("Hebrew", "שלח ״שָׁלוֹם״ אל דנה (12)?");
        stays("Persian joiner", "بفرست «می\u200cخواهم کتاب\u200cها را»");
        stays("Persian joiner after Latin", "فایل PDF\u200cها");
        stays("Urdu", "کیا آپ یہ بھیجنا چاہتے ہیں؟");
        stays("Hindi", "क्\u200dष और क्\u200cष, भेजें?");
        stays("Nepali", "गर्\u200dयो");
        stays("Malayalam, Sinhala", "ന്\u200d ශ්\u200dරී");
        stays("Thai", "ส่งข้อความ");
        stays("Chinese, Japanese, Korean", "发送 送信する 보내기 葛\udb40\udd00");
        stays("family emoji", "👨\u200d👩\u200d👧\u200d👦 👩🏽\u200d💻 🏳\ufe0f\u200d🌈 ❤\ufe0f\u200d🔥 1\ufe0f\u20e3");
        stays("flags", "🇳🇵 \ud83c\udff4\udb40\udc67\udb40\udc62\udb40\udc73\udb40\udc63\udb40\udc74\udb40\udc7f");
        is("Hebrew with marks", SeenText.of("שלום \u200e+972 50\u200e, \u2068Dana\u2069"), "שלום \u200e+972 50\u200e, \u2068Dana\u2069");
        is("Arabic label in a pair", SeenText.of("\u202bإرسال 12\u202c\u200f"), "\u202bإرسال 12\u202c\u200f");
        is("a phone number in a pair", SeenText.of("تماس \u202a+49 123\u202c"), "تماس \u202a+49 123\u202c");

        is("an override is shown", SeenText.of("host \u202emoc.elpmaxe\u202c/up"), "host [U+202E]moc.elpmaxe/up");
        is("an override in a pair", SeenText.of("\u202e\u2066'; b; '\u2069\u2066c\u2069\u202c"), "[U+202E]\u2066'; b; '\u2069\u2066c\u2069");
        is("a right-to-left pair around Latin", SeenText.of("a \u2067b 12 34\u2069 c"), "a b 12 34 c");
        is("single marks in Latin", SeenText.of("pay \u200f12 34\u200f now"), "pay 12 34 now");
        is("Hebrew elsewhere doesn't keep them", SeenText.of("pay \u200f12 34\u200f now שלום"), "pay 12 34 now שלום");
        is("a pair that isn't closed", SeenText.of("a \u2066b\nc"), "a b\nc");
        is("no width", SeenText.of("P\u200ba\u00ady\u2060 \ufeffn\u200do\u200cw"), "Pay now");
        is("unseen letters", SeenText.of("ok\udb40\udc61\udb40\udc62!"), "ok!");
        is("line ends", SeenText.of("a\r\nb\u2028c\u0085d"), "a\nb\nc\nd");
        is("a control character", SeenText.of("a\u0008b\tc"), "a[U+0008]b\tc");
        is("null", String.valueOf(SeenText.of(null)), "null");

        is("a usual command", SeenText.command("ls -l\nrm x", false), "ls -l\nrm x");
        is("a command shows all", SeenText.command("a '\u202e\u2066' b\u200b \u200f1\u2028#\r c\u200dd", false),
                "a '[U+202E][U+2066]' b[U+200B] [U+200F]1[U+2028]#[U+000D] c[U+200D]d");
        is("a command in a right-to-left language", SeenText.command("ls\n\nrm x;", true), "\u2066ls\u2069\n\n\u2066rm x;\u2069");
        is("a command with a Hebrew file", SeenText.command("rm א.txt 1", false), "\u2066rm א.txt 1\u2069");

        is("a name without marks", SeenText.label("\u202eyaP\u202c \u200bP\u200da\u00ady\u200f"), "yaP Pay");
        is("a name in Arabic", SeenText.label("\u200fإرسال\u200e"), "إرسال");

        for (String s : new String[]{"\u202e\u2066x\u2069", "a\u2067\u2066b\u2069 א\u200e1", "\u200d\u200c👨\u200d", "ا\u200d\u200dب"}) {
            is("done again", SeenText.of(SeenText.of(s)), SeenText.of(s));
        }
        for (String s : new String[]{"rm '\u202e' א", "ls; rm x"}) {
            String card = "Run:\n" + SeenText.command(s, true);
            is("a command stays on its card", SeenText.of(card), card);
        }
        System.out.println("seen text: " + checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
