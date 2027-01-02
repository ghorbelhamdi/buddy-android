package app.buddy.assistant;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;

/** Run by tools/tiletap-test.sh. */
public final class TileTapTest {
    private static int checks, failed;

    private static void check(String what, Object got, Object want) {
        checks++;
        if (!got.equals(want)) {
            failed++;
            System.out.println("FAIL " + what + ": got " + got + ", expected " + want);
        }
    }

    /** args: a file with the tile's name in each language, and the manifest that declares it. */
    public static void main(String[] args) throws Exception {
        // on: a tap switches it off, always
        for (boolean consent : new boolean[]{false, true}) {
            for (boolean locked : new boolean[]{false, true}) {
                check("on, consent " + consent + ", locked " + locked, TileTap.of(true, consent, locked, false), TileTap.Do.OFF);
            }
        }
        // over a bank's app it goes off for that one only, and comes back by itself; on the lock screen no app is in front
        check("on, over a bank's app", TileTap.of(true, true, false, true), TileTap.Do.ASIDE);
        check("on, locked, a bank's app under it", TileTap.of(true, true, true, true), TileTap.Do.OFF);
        // off: on at once only with the user's yes and the phone unlocked
        check("off", TileTap.of(false, true, false, false), TileTap.Do.ON);
        check("off, over a bank's app", TileTap.of(false, true, false, true), TileTap.Do.ON);
        check("off, never agreed to", TileTap.of(false, false, false, false), TileTap.Do.ASK);
        check("off, locked", TileTap.of(false, true, true, false), TileTap.Do.UNLOCK);
        check("off, locked, never agreed to", TileTap.of(false, false, true, false), TileTap.Do.UNLOCK);
        // the phone was unlocked for it
        check("unlocked", TileTap.afterUnlock(false, true), TileTap.Do.ON);
        check("unlocked, never agreed to", TileTap.afterUnlock(false, false), TileTap.Do.ASK);
        check("unlocked, and it is on by now", TileTap.afterUnlock(true, true), TileTap.Do.NOTHING);

        // agents are kept off it, whatever language Quick Settings speaks and whatever follows the name
        List<String> names = Files.readAllLines(Paths.get(args[0]), StandardCharsets.UTF_8);
        check("languages", names.size(), 20);
        for (String name : names) {
            check(name, OwnTile.named(name, names), true);
            check(name + ", with its state", OwnTile.named(name + ", 1", names), true);
        }
        check("over two lines", OwnTile.named(" Phone\ncontrol\u00a0On", names), true);
        check("with unseen marks", OwnTile.named("\u200fPhone \u200bcontrol", names), true);
        check("in capitals", OwnTile.named("PHONE CONTROL", names), true);
        for (String other : new String[]{"", "Phone", "Internet", "Do Not Disturb, Off", "Remote control", "Call the phone control desk"}) {
            check(other, OwnTile.named(other, names), false);
        }
        check("a notification", OwnTile.notice("com.android.systemui:id/expandableNotificationRow"), true);
        check("a part of one", OwnTile.notice("com.android.systemui:id/expanded"), false);
        check("without an id", OwnTile.notice(null), false);
        check("no text", OwnTile.named(null, names), false);
        check("no full Buddy", OwnTile.named("Phone control", java.util.Collections.<String>emptyList()), false);
        check("a name that is empty", OwnTile.named("Internet", java.util.Collections.singletonList("")), false);
        // only where the system draws it
        check("the system", OwnTile.drawnBy("com.android.systemui"), true);
        check("a phone maker's part of it", OwnTile.drawnBy("com.oplus.systemui.plugins"), true);
        check("another app", OwnTile.drawnBy("com.android.chrome"), false);
        check("no package", OwnTile.drawnBy(null), false);
        // the class it is looked up by is the tile the manifest declares, with that name
        String manifest = new String(Files.readAllBytes(Paths.get(args[1])), StandardCharsets.UTF_8);
        int at = manifest.indexOf("android:name=\"" + OwnTile.SERVICE.substring(OwnTile.APP.length()) + "\"");
        check("in the manifest", at >= 0, true);
        check("its name there", manifest.substring(Math.max(at, 0)).split(">")[0].contains("android:label=\"@string/phone_control\""), true);

        System.out.println(checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
