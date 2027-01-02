package app.buddy.assistant;

import java.util.Locale;

/**
 * The full Buddy's Phone control tile in Quick Settings, and the button of its notices that does the same. It is the switch
 * in Buddy's settings that agents may never tap, but the system draws both and says nowhere whose they are: only their
 * words tell (ScreenGuard.ownTile). Plain Java, so tools/tiletap-test.sh runs it on a computer.
 */
final class OwnTile {
    static final String APP = "app.buddy.assistant", SERVICE = "app.buddy.assistant.PhoneControlTile";
    /** Texts of the full Buddy's: the title of its notice while phone control is off, and the button of the one while it is away. */
    static final String[] WORDS = {"phone_control_off_title", "aside_on"};

    private OwnTile() {
    }

    /** Is Quick Settings drawn by this package? The system's own, or a phone maker's part of it (com.oplus.systemui.plugins). */
    static boolean drawnBy(CharSequence pkg) {
        return pkg != null && pkg.toString().contains("systemui");
    }

    /** The id of a whole notification in Android's list of them. */
    static final String ROW = "com.android.systemui:id/expandableNotificationRow";

    static boolean notice(String id) {
        return id != null && id.endsWith(ROW.substring(ROW.indexOf(':')));
    }

    /** says: a text of what would be tapped. names: the tile's name, in each language. Its state may follow ("Phone control, On"). */
    static boolean named(CharSequence says, Iterable<String> names) {
        if (says == null) return false;
        String s = simple(says.toString());
        for (String name : names) {
            String n = simple(name);
            if (!n.isEmpty() && s.startsWith(n)) return true;
        }
        return false;
    }

    private static String simple(String s) {
        return SeenText.label(s).replaceAll("[\\s\\u00a0]+", " ").trim().toLowerCase(Locale.ROOT);
    }
}
