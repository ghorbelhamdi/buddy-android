package app.buddy.assistant;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Run by tools/backup-keys-test.sh with the path of Prefs.java. */
public final class BackupKeysTest {
    private static int checks, failed;

    private static void check(String what, boolean ok) {
        checks++;
        if (ok) return;
        failed++;
        System.out.println("FAIL " + what);
    }

    private static boolean taken(String k, Object v) {
        return BackupKeys.known(Collections.singletonMap(k, v)).containsKey(k);
    }

    public static void main(String[] args) throws Exception {
        String prefs = new String(Files.readAllBytes(Paths.get(args[0])), "UTF-8");
        prefs = prefs.substring(0, prefs.indexOf("static String[] installFailure(")) // (a file of its own, in no backup)
                + prefs.substring(prefs.indexOf("static java.util.Set<String> busyChats("));
        Map<String, Class<?>> types = new HashMap<>();
        types.put("String", String.class);
        types.put("Boolean", Boolean.class);
        types.put("Int", Integer.class);
        types.put("Long", Long.class);
        types.put("Float", Float.class);
        types.put("StringSet", java.util.Set.class);
        // every setting Prefs has: it stays this phone's, or it is taken with the type Prefs reads
        Matcher m = Pattern.compile("[.](?:get|put)(StringSet|String|Boolean|Int|Long|Float)\\((?:npm \\? \"\\w+\" : )?\"([\\w:]+)\"( \\+)?").matcher(prefs);
        TreeSet<String> seen = new TreeSet<>();
        while (m.find()) {
            String[] names = m.group(3) == null ? new String[]{m.group(2)} : m.group(2).equals("guard_")
                    ? new String[]{"guard_allow", "guard_ask", "guard_seen"} : new String[]{m.group(2) + "x"};
            for (String k : names) {
                seen.add(k);
                Class<?> t = BackupKeys.type(k);
                check(k + ": on no list of BackupKeys, or with another type", BackupKeys.stays(k) || t == types.get(m.group(1)));
            }
        }
        check("the settings were found", seen.size() > 120 && seen.contains("theme_mode") && seen.contains("agent_plan_x"));

        check("another type isn't taken", taken("theme_mode", "dark") && !taken("theme_mode", 1) && !taken("accent", "red")
                && taken("accent", 1) && !taken("app_safety_com.example", true) && !taken("rules", 1));
        check("nor one Buddy doesn't know", !taken("something_new", "x"));
        check("nor one that stays", !taken("token", "x") && !taken("bg_shell", true) && !taken("tool_on:sms_list", true)
                && !taken("guard_allow", "[]") && !taken("agent_default_claude", "x") && !taken("reviewer_model_codex", "x"));

        check("the stricter one counts", BackupKeys.looser("voice_cards", true) && !BackupKeys.looser("voice_cards", false)
                && BackupKeys.looser("web_screens", true) && !BackupKeys.looser("web_screens", false)
                && BackupKeys.looser("assist_unlocked_only", false) && !BackupKeys.looser("assist_unlocked_only", true));
        check("this phone's where the backup has none", BackupKeys.looser("voice_cards", null));
        check("any other is just taken", !BackupKeys.looser("speak", true) && !BackupKeys.looser("speak", null));
        System.out.println(failed == 0 ? "All " + checks + " checks passed" : failed + " of " + checks + " checks failed");
        if (failed > 0) System.exit(1);
    }
}
