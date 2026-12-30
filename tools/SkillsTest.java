package app.buddy.assistant;

import android.content.Context;
import android.net.Uri;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.TreeMap;

/** Run by tools/skills-test.sh. */
public final class SkillsTest {
    private static final String MINE = "---\nname: memory\ndescription: My own\n---\n\nMine.\n";
    private static int checks, failed, homes;
    private static File files;
    private static String ours;
    private static Context c;
    private static File dir;

    private static void check(String what, Object got, Object want) {
        checks++;
        if (String.valueOf(got).equals(String.valueOf(want))) return;
        failed++;
        System.out.println("FAIL " + what + ": got '" + got + "', want '" + want + "'");
    }

    /** A new home; what is in its memory folder: a file's name and its text, in turn. */
    private static void home(String... has) throws Exception {
        c = new Context(new File(files, "home" + ++homes));
        dir = new File(c.linux, "root/.agents/skills/memory");
        if (has.length == 0) c.linux.mkdirs();
        for (int i = 0; i < has.length; i += 2) file(has[i], has[i + 1]);
    }

    private static void file(String name, String text) throws Exception {
        dir.mkdirs();
        Files.write(new File(dir, name).toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    /** What the folder holds: each file with whose it is. */
    private static String holds() throws Exception {
        TreeMap<String, String> m = new TreeMap<>();
        File[] fs = dir.listFiles();
        if (fs != null) for (File f : fs) {
            String s = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            m.put(f.getName(), s.equals(ours) ? "Buddy's" : s.startsWith("---\n# buddy:memory") ? "Buddy's, old" : "the user's");
        }
        return m.toString();
    }

    private static Skills.Skill skill() {
        for (Skills.Skill s : Skills.all(c)) if (s.name.equals("memory")) return s;
        return null;
    }

    private static String refused(java.util.concurrent.Callable<?> what) throws Exception {
        try {
            what.call();
            return "done";
        } catch (IllegalArgumentException e) {
            return "refused";
        }
    }

    public static void main(String[] a) throws Exception {
        files = new File(a[0]).getCanonicalFile();
        ours = new String(Files.readAllBytes(new File(a[1]).toPath()), StandardCharsets.UTF_8);
        String old = ours + "\nAn older text.\n";
        String[] fm = SkillText.frontMatter(ours);
        check("its header", fm[0] + (fm[1].startsWith("Keeps what the user wants remembered") ? " and what it does" : ""),
                "memory and what it does");

        home();
        Skills.putMemory(c, ours);
        check("new: there, and off", holds(), "{SKILL.md.off=Buddy's}");
        Skills.Skill s = skill();
        check("a skill of Buddy's with a switch", s.buddys() + " " + s.hasSwitch() + " " + s.on, "true true false");
        check("no agent has it", Skills.find(c, "memory"), null);
        check("nor with /, Claude Code", Skills.prompt(c, "claude", "/memory"), null);
        check("nor another", Skills.prompt(c, "codex", "/memory"), null);
        check("switched on", Skills.setOn(s, true) + " " + holds(), "true {SKILL.md=Buddy's}");
        check("picked with /, Claude Code gets it too", Skills.prompt(c, "claude", "/memory tea") != null, true);
        check("an import doesn't write over it",
                refused(() -> Skills.importUri(c, new Uri(MINE.getBytes(StandardCharsets.UTF_8)))) + " " + holds(), "refused {SKILL.md=Buddy's}");
        check("nor a new one", refused(() -> Skills.create(c, "Memory", "x", "x")) + " " + holds(), "refused {SKILL.md=Buddy's}");
        Skills.putMemory(c, ours);
        check("the next start leaves it on", holds(), "{SKILL.md=Buddy's}");
        check("switched off", Skills.setOn(skill(), false) + " " + holds(), "true {SKILL.md.off=Buddy's}");

        home("SKILL.md", old);
        Skills.putMemory(c, ours);
        check("an update while on", holds(), "{SKILL.md=Buddy's}");
        home("SKILL.md.off", old);
        Skills.putMemory(c, ours);
        check("an update while off", holds(), "{SKILL.md.off=Buddy's}");

        for (String name : new String[]{"SKILL.md", "SKILL.md.off"}) {
            home(name, MINE);
            Skills.putMemory(c, ours);
            check("the user's own, " + name, holds(), "{" + name + "=the user's}");
            check("is theirs", skill().buddys() + " " + skill().hasSwitch(), "false true");
        }
        check("with / Claude Code looks itself", Skills.prompt(c, "claude", "/memory"), null);
        home("notes.txt", "a note");
        Skills.putMemory(c, ours);
        check("a folder of the user's by that name", holds(), "{notes.txt=the user's}");
        home(".SKILL.md.off.buddy-tmp", "---");
        Skills.putMemory(c, ours);
        check("one that was cut off as it was written", new File(dir, "SKILL.md.off").isFile(), true);
        home();
        File else_ = new File(c.linux, "root/mine");
        else_.mkdirs();
        dir.getParentFile().mkdirs();
        Files.write(new File(else_, "SKILL.md").toPath(), ours.getBytes(StandardCharsets.UTF_8));
        Files.createSymbolicLink(dir.toPath(), java.nio.file.Paths.get("/root/mine"));
        Skills.putMemory(c, ours + "newer");
        check("a link of the user's", holds() + " " + skill().buddys() + " " + skill().hasSwitch(), "{} false false");

        // one that only Claude Code has, to every agent: Buddy's makes room while it is off
        for (boolean on : new boolean[]{false, true}) {
            home();
            Skills.putMemory(c, ours);
            if (on) Skills.setOn(skill(), true);
            File claude = new File(c.linux, "root/.claude/skills/memory");
            claude.mkdirs();
            Files.write(new File(claude, "SKILL.md").toPath(), MINE.getBytes(StandardCharsets.UTF_8));
            check("the user's to every agent, Buddy's " + (on ? "on" : "off"), refused(() -> {
                Skills.share(c, Skills.claudeOnly(c).get(0));
                return null;
            }) + " " + holds() + " " + claude.exists(), on ? "refused {SKILL.md=Buddy's} true" : "done {SKILL.md=the user's} false");
        }

        // after a restore: the backup's file beside this phone's
        home("SKILL.md", old, "SKILL.md.off", ours);
        Skills.putMemory(c, ours);
        check("restored, on in the backup", holds(), "{SKILL.md=Buddy's}");
        home("SKILL.md", ours, "SKILL.md.off", MINE);
        Skills.putMemory(c, ours);
        check("restored, the user's own that was off", holds(), "{SKILL.md.off=the user's}");
        home("SKILL.md", MINE, "SKILL.md.off", ours);
        Skills.putMemory(c, ours);
        check("restored, the user's own that was on", holds(), "{SKILL.md=the user's}");
        System.out.println("skills: " + checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
