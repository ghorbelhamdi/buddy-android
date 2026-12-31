package app.buddy.assistant;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Run by tools/backup-plan-test.sh, with an empty folder. */
public final class BackupPlanTest {
    private static int checks, failed;
    private static final Set<String> NONE = Collections.emptySet();
    private static final Map<String, List<String>> NOTHING = Collections.emptyMap();

    private static void check(String what, boolean ok) {
        checks++;
        if (!ok) {
            failed++;
            System.out.println("FAIL " + what);
        }
    }

    private static BackupPlan.Chat chat(String id, String parent, boolean incognito, String folder, boolean own, String made, String... files) {
        return new BackupPlan.Chat(id, parent, incognito, folder, own, made, Arrays.asList(files));
    }

    private static Set<String> set(String... s) {
        return new HashSet<>(Arrays.asList(s));
    }

    private static void plan() {
        BackupPlan p = new BackupPlan(Arrays.asList(
                chat("a", "", false, "chats/a", true, "chats/a", "pic"),
                chat("b", "", true, "chats/b", true, "chats/b", "secret"),
                chat("m", "b", false, "chats/b/team/m", false, ""), // (a member whose own mark is off)
                chat("n", "a", true, "", false, ""), // (a member that is private alone, from before)
                chat("p", "", true, "flappy", false, "chats/p"), // (moved to a project, which is the user's)
                chat("h", "", true, "chats/old", true, "chats/h"), // (it was handed another's folder)
                chat("o", "gone", false, "", false, "")), // (its chat isn't there)
                Collections.singletonMap("d", Arrays.asList("chats/d", "sub-agents/d")));
        check("saved: the normal chats, in order", p.saved.equals(Arrays.asList("a", "o")));
        check("hidden", p.hidden.equals(set("b", "m", "n", "p", "h", "d")));
        check("own, made and handed-over folders", p.folders.containsAll(Arrays.asList("chats/b", "chats/p", "chats/old", "chats/h", "chats/d")));
        check("helpers' folders", p.folders.containsAll(Arrays.asList("sub-agents/m", "sub-agents/d")));
        check("no project, no normal chat's folder", !p.folders.contains("flappy") && !p.folders.contains("chats/a")
                && !p.folders.contains("chats/b/team/m"));
        check("the teams' folders of the private ones alone", p.folders.containsAll(Arrays.asList("team-b", "team-p", "team-d"))
                && !p.folders.contains("team-a"));
        BackupPlan loop = new BackupPlan(Arrays.asList(chat("x", "y", false, "", false, ""), chat("y", "x", false, "", false, "")), NOTHING);
        check("chats that name each other end", loop.saved.size() == 2);
    }

    private static void seen() {
        BackupPlan.Chat was = chat("b", "", true, "chats/b", true, "chats/b", "secret");
        BackupPlan p = new BackupPlan(Arrays.asList(chat("a", "", false, "", false, ""), was), NOTHING);
        PrivateSeen.add(BackupPlan.names(chat("z", "", true, "", false, "")));
        check("no backup: nothing kept", PrivateSeen.added().isEmpty() && !PrivateSeen.on());
        PrivateSeen.begin();
        check("nothing happened", !p.missed(PrivateSeen.added(), NONE));
        PrivateSeen.add(BackupPlan.names(was));
        PrivateSeen.add(BackupPlan.names("b", Arrays.asList("chats/b", "sub-agents/b", "team-b")));
        PrivateSeen.add(set("claude-session=1"));
        check("one that was left out goes: no abort", !p.missed(PrivateSeen.added(), set("claude-session=1")));
        check("a record that wasn't left out", p.missed(PrivateSeen.added(), NONE));
        PrivateSeen.end();
        check("forgotten after", PrivateSeen.added().isEmpty());
        for (BackupPlan.Chat c : new BackupPlan.Chat[]{chat("a", "", true, "", false, ""),
                chat("b", "", true, "chats/renamed", true, "chats/b", "secret"),
                chat("b", "", true, "chats/b", true, "chats/b", "secret", "another")}) {
            PrivateSeen.begin();
            PrivateSeen.add(BackupPlan.names(c));
            check("added: " + BackupPlan.names(c), p.missed(PrivateSeen.added(), NONE));
            PrivateSeen.end();
        }
        PrivateSeen.begin();
        PrivateSeen.add(BackupPlan.names(chat("c", "", true, "", false, "")));
        BackupPlan after = new BackupPlan(Arrays.asList(chat("a", "", false, "", false, ""), was), NOTHING); // (c came and went)
        PrivateSeen.add(after.leftOut());
        check("came and went", p.missed(PrivateSeen.added(), NONE));
        PrivateSeen.begin();
        PrivateSeen.end();
        check("another backup's end changes nothing", p.missed(PrivateSeen.added(), NONE));
        PrivateSeen.end();
    }

    private static void path() {
        check("a helper's folder", BackupPlan.isHelperFolder("sub-agents/0123456789ab")
                && BackupPlan.isHelperFolder(BackupPlan.helperFolder("ffffffffffff")));
        for (String bad : new String[]{null, "", "sub-agents", "sub-agents/", "sub-agents/..", "sub-agents/../0123456789ab",
                "sub-agents/0123456789ab/", "sub-agents/0123456789ab/x", "sub-agents//0123456789ab", "/sub-agents/0123456789ab",
                "./sub-agents/0123456789ab", "sub-agents/0123456789a", "sub-agents/0123456789abc", "sub-agents/0123456789AB",
                "sub-agents/link", "sub-agents/0123456789ab\n", "chats/0123456789ab", "x/sub-agents/0123456789ab"})
            check("not a helper's folder: " + bad, !BackupPlan.isHelperFolder(bad));
        check("a team's folder", BackupPlan.isTeamFolder(BackupPlan.teamFolder("0123456789ab")));
        for (String bad : new String[]{null, "", "team-", "team-site", "team-0123456789a", "team-0123456789abc", "team-0123456789AB",
                "team-0123456789ab/x", "team-0123456789ab/", "x/team-0123456789ab", "team-..", "team-0123456789ab\n"})
            check("not a team's folder: " + bad, !BackupPlan.isTeamFolder(bad));
    }

    private static void keep() {
        check("another folder: as it was", "a\nchats/x\n#forget".equals(BackupPlan.keep("a\nchats/x\n#forget", "chats/xy")));
        check("a folder below isn't the chat's", "a\nchats/x/y".equals(BackupPlan.keep("a\nchats/x/y", "chats/x")));
        check("one of two goes", "a\nsub-agents/a\n#forget".equals(BackupPlan.keep("a\nchats/x\nsub-agents/a\n#forget", "chats/x/y")));
        check("the last one: that part is done", "a\n#folders".equals(BackupPlan.keep("a\nchats/x", "chats/x")));
        check("the last one, the rest done", BackupPlan.keep("a\nchats/x\n#forget", "chats/x") == null);
        check("an id alone", "a".equals(BackupPlan.keep("a", "a")));
    }

    private static File dir(File in, String name, String... files) throws IOException {
        File d = new File(in, name);
        if (!d.mkdirs()) throw new IOException(name);
        for (String f : files) Files.write(new File(d, f).toPath(), name.getBytes());
        return d;
    }

    /** What is there: "chats:a.json chats.old:b.json". */
    private static String there(File in) {
        StringBuilder b = new StringBuilder();
        for (String n : new String[]{"chats", "chats.new", "chats.old"}) {
            String[] l = new File(in, n).list();
            if (l == null) continue;
            Arrays.sort(l);
            b.append(b.length() > 0 ? " " : "").append(n).append(':').append(String.join(",", l));
        }
        return b.toString();
    }

    private static int cases;

    /** A start with these folders ("chats:a.json") leaves these. */
    private static void start(File root, String had, boolean inSettings, String left) throws IOException {
        File in = dir(root, "start" + cases++);
        for (String d : had.isEmpty() ? new String[0] : had.split(" ")) {
            String files = d.substring(d.indexOf(':') + 1);
            dir(in, d.substring(0, d.indexOf(':')), files.isEmpty() ? new String[0] : files.split(","));
        }
        new ChatsSwap(in).atStart(inSettings);
        check("start with \"" + had + "\": " + there(in), there(in).equals(left));
    }

    private static void swap(File root) throws IOException {
        start(root, "", false, "");
        start(root, "chats:a.json", false, "chats:a.json");
        start(root, "chats:a.json chats.new:b.json", false, "chats:a.json"); // cut off while writing
        start(root, "chats.new:b.json chats.old:a.json", false, "chats:a.json"); // between the two names
        start(root, "chats.old:a.json", false, "chats:a.json");
        start(root, "chats:b.json chats.old:a.json", false, "chats:b.json chats.old:a.json"); // in place: until it has read them
        start(root, "chats: chats.old:a.json", false, "chats:a.json"); // an older backup's chats, its settings not there yet
        start(root, "chats:x.json.tmp chats.old:a.json", false, "chats:a.json");
        start(root, "chats: chats.old:a.json", true, "chats: chats.old:a.json"); // ...and there

        File in = dir(root, "good");
        dir(in, "chats", "a.json", "b.json");
        dir(in, "chats.old", "older.json");
        dir(in, "chats.new", "stray.json");
        ChatsSwap s = new ChatsSwap(in);
        ChatsSwap.write(new File(s.begin(), "c.json"), "new".getBytes());
        check("written beside", there(in).equals("chats:a.json,b.json chats.new:c.json chats.old:older.json"));
        s.swap();
        check("in place, the others aside", there(in).equals("chats:c.json chats.old:a.json,b.json"));
        s.undo(true);
        check("called off", there(in).equals("chats:a.json,b.json"));
        ChatsSwap.write(new File(s.begin(), "c.json"), "new".getBytes());
        s.undo(false);
        check("called off before", there(in).equals("chats:a.json,b.json"));
        ChatsSwap.write(new File(s.begin(), "c.json"), "new".getBytes());
        s.swap();
        s.atStart(false);
        s.done();
        check("after a good start", there(in).equals("chats:c.json"));
        try {
            s.swap(); // (nothing written)
            check("nothing to put in place", false);
        } catch (IOException e) {
            check("the chats stay without new ones", there(in).equals("chats:c.json"));
        }
    }

    private static void put(File root, String path, String text) throws IOException {
        File f = new File(root, path);
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), text.getBytes("UTF-8"));
    }

    /** Runs keepMemory on a phone and an unpacked backup: the skill's files left in the backup, and the notes kept. */
    private static String memory(File root, String name, String phoneSkill, String backupSkill, String phoneNote, String backupNote)
            throws IOException {
        File phone = new File(root, name + "/phone"), backup = new File(root, name + "/backup");
        phone.mkdirs();
        backup.mkdirs();
        String skill = "root/.agents/skills/memory/", notes = "root/.buddy/work/buddy-memory/main.md";
        if (phoneSkill != null) put(phone, skill + "SKILL.md.off", phoneSkill);
        if (backupSkill != null) put(backup, skill + "SKILL.md.off", backupSkill);
        if (phoneNote != null) put(phone, notes, phoneNote);
        if (backupNote != null) put(backup, notes, backupNote);
        Process p = new ProcessBuilder("sh", "-c", "if " + BackupPlan.keepMemory(backup.getPath(), phone.getPath()) + "; then exit 0; fi; exit 3")
                .inheritIO().start();
        int status;
        try {
            status = p.waitFor();
        } catch (InterruptedException e) {
            throw new IOException(e);
        }
        String kept = "";
        File[] in = new File(phone, "root/.buddy/work").listFiles();
        if (in != null) for (File f : in) if (f.getName().matches("buddy-memory-before-restore-[0-9]{8}-[0-9]{6}"))
            kept += new String(Files.readAllBytes(new File(f, "main.md").toPath()), "UTF-8");
        if (kept.isEmpty() && in != null && in.length > 1) kept = "(a folder)";
        if ("".equals(phoneNote) || "".equals(backupNote)) kept += new File(backup, notes).exists() ? " restores" : " restores none";
        return status + (new File(backup, skill).exists() ? " skill" : "") + " kept:" + kept;
    }

    private static void memory(File root) throws IOException {
        String ours = "---\n# buddy:memory\nname: memory\n---\n", mine = "---\nname: memory\n---\n";
        check("a new phone", memory(root, "new", null, ours, null, "a").equals("0 skill kept:"));
        check("a backup without notes", memory(root, "none", ours, ours, "a", null).equals("0 skill kept:"));
        check("a backup with an empty main note", memory(root, "empty", ours, ours, "a", "").equals("0 skill kept: restores none"));
        check("an empty main note here", memory(root, "fresh", ours, ours, "", "a").equals("0 skill kept: restores"));
        check("empty ones on both sides", memory(root, "both", ours, ours, "", "").equals("0 skill kept: restores none"));
        check("the same notes", memory(root, "same", ours, ours, "a", "a").equals("0 skill kept:"));
        check("newer notes are kept", memory(root, "newer", ours, ours, "newer", "a").equals("0 skill kept:newer"));
        check("the user's own skill isn't written over", memory(root, "own", mine, ours, null, null).equals("0 kept:"));
        check("the user's own from the backup comes back", memory(root, "back", ours, mine, null, null).equals("0 skill kept:"));
    }

    public static void main(String[] args) throws IOException {
        plan();
        seen();
        path();
        keep();
        swap(new File(args[0]));
        memory(new File(args[0], "memory"));
        System.out.println(checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
