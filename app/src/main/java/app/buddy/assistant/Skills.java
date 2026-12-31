package app.buddy.assistant;

import android.content.Context;
import android.net.Uri;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Skills shared by the agents (Settings → Skills): folders with a SKILL.md (a name and description up top, then the
 * instructions), the format Claude, ChatGPT and Codex use. They live in ~/.agents/skills in Buddy's Linux, where Codex
 * and OpenCode look; buddy-run links each into ~/.claude/skills for Claude Code. An agent uses one when a task fits, or
 * when the user picks it with / in the message box. Agents know a skill by its SKILL.md: in the folder of one that is
 * switched off that file is called SKILL.md.off, so nothing is lost and no agent finds it.
 */
final class Skills {
    static final class Skill {
        final String name, description;
        final File dir;
        private final File root;
        /** Its folder as Linux calls it, a link of the user's followed. */
        private final String at;
        final boolean on;
        /** In Claude Code's own folder: no other agent has it. */
        final boolean claude;
        private final boolean memory;

        Skill(File root, File dir, String at, boolean claude) {
            this.root = root;
            this.dir = dir;
            this.at = at;
            this.claude = claude;
            name = dir.getName();
            on = new File(root, at + "/" + MD).isFile();
            String text = text();
            description = SkillText.frontMatter(text)[1];
            memory = !claude && name.equals(MEMORY) && !isLink(dir) && text.startsWith(MARK);
        }

        /** Its SKILL.md, whether it's on or off. */
        String text() {
            return read(root, at + "/" + (on ? MD : OFF));
        }

        /** One that comes with Buddy (see OWN and MEMORY). */
        boolean buddys() {
            return memory || !claude && name.equals(OWN);
        }

        /** Not OWN, which buddy-run names to the agents, nor a link: its files are kept in another place. */
        boolean hasSwitch() {
            return (memory || !buddys()) && !isLink(dir);
        }
    }

    private static final String MD = "SKILL.md", OFF = "SKILL.md.off";

    private Skills() {
    }

    /** Buddy's own skill, kept up to date with Buddy: not the user's to delete or to write over. */
    static final String OWN = "android-app";

    /**
     * What the user wants remembered (linux/memory): comes with Buddy too, off until the user switches it on. A skill of
     * the user's own can have this name, and is left alone: Buddy's starts with MARK, which buddy-run looks for as well.
     */
    static final String MEMORY = "memory";
    private static final String MARK = "---\n# buddy:memory";

    /**
     * Puts Buddy's memory skill there, switched off, or its text of now into the one that is there, on or off as it is.
     * Anything else by that name is the user's: Buddy's isn't added then.
     */
    static synchronized void putMemory(Context c, String text) throws java.io.IOException {
        String at = path(c) + "/" + MEMORY + "/";
        for (Skill s : all(c)) {
            if (!s.name.equals(MEMORY)) continue;
            if (s.memory && !s.text().equals(text)) LinuxPath.write(Linux.root(c), at + (s.on ? MD : OFF), text, 0600);
            return;
        }
        File d = new File(dir(c), MEMORY);
        String[] in = d.list();
        if (isLink(d) || in == null && d.exists()) return;
        // (a folder with nothing but a file cut off as it was written, see LinuxPath, is as good as none)
        if (in != null) for (String f : in) if (!f.startsWith(".")) return;
        LinuxPath.write(Linux.root(c), at + OFF, text, 0600);
    }

    /**
     * Before Buddy's skill is written: one of the user's that has its name moves to a name of its own (also a changed
     * copy of Buddy's from before 2.9, which was kept elsewhere and had no new-app.sh). False when it couldn't: Buddy's
     * isn't written over it then.
     */
    static boolean makeRoom(Context c) {
        String at = path(c) + "/";
        File root = Linux.root(c), d = new File(dir(c), OWN), md = new File(d, "SKILL.md");
        if (!md.isFile() || read(root, at + OWN + "/SKILL.md").contains("new-app.sh")) return true; // (none there, or Buddy's)
        String n = OWN + "-mine";
        for (int i = 2; new File(dir(c), n).exists(); i++) n = OWN + "-mine-" + i;
        File to = new File(dir(c), n);
        if (!d.renameTo(to)) return false;
        try {
            String moved = at + n + "/SKILL.md", text = new String(LinuxPath.read(root, moved, Integer.MAX_VALUE), StandardCharsets.UTF_8);
            LinuxPath.write(root, moved, text.replaceFirst("(?m)^name:.*$", "name: " + n), 0600);
        } catch (Exception ignored) { // (moved, under its old name inside: nothing is lost)
        }
        return true;
    }

    static File dir(Context c) {
        return new File(Linux.root(c), path(c));
    }

    /** Their folder as Linux calls it: ~/.agents may be a link of the user's to another folder there. */
    private static String path(Context c) {
        try {
            return LinuxPath.followed(Linux.root(c), "/root/.agents/skills");
        } catch (java.io.IOException e) { // (links in a circle: nothing is there)
            return "/root/.agents/skills";
        }
    }

    /** The shared skills, with those switched off: for the pages that manage them. Anything else takes enabled. */
    static List<Skill> all(Context c) {
        return in(c, dir(c), false);
    }

    /** The shared skills the agents have. */
    static List<Skill> enabled(Context c) {
        List<Skill> out = all(c);
        out.removeIf(s -> !s.on);
        return out;
    }

    /** The skills Claude Code keeps itself, on and off: folders of its own next to the links buddy-run makes there. */
    static List<Skill> claudeOnly(Context c) {
        File own = new File(Linux.root(c), "root/.claude/skills");
        return isLink(own) ? new ArrayList<>() : in(c, own, true);
    }

    private static List<Skill> in(Context c, File folder, boolean claude) {
        List<Skill> out = new ArrayList<>();
        File root = Linux.root(c);
        File[] ds = folder.listFiles();
        if (ds == null) return out;
        java.util.Arrays.sort(ds);
        for (File d : ds) {
            // (Claude Code keeps what it deleted and what it got from the user's account there too)
            if (claude && (isLink(d) || d.getName().startsWith(".") || d.getName().equals("synced"))) continue;
            String at;
            try {
                at = LinuxPath.followed(root, d.getPath().substring(root.getPath().length()));
            } catch (java.io.IOException e) {
                continue;
            }
            File md = new File(root, at + "/" + MD), off = new File(root, at + "/" + OFF);
            if (!md.isFile() && !off.isFile()) continue;
            // Both: a backup or an import brought it back, so it's on. (Off is looked at first: were it the other way
            // round, a skill switched off between the two looks would lose its only file.) Buddy's memory skill goes when
            // the one that is off is the user's own.
            if (off.isFile() && md.isFile() && !isLink(d)) {
                boolean theirs = d.getName().equals(MEMORY) && !claude && read(root, at + "/" + MD).startsWith(MARK)
                        && !read(root, at + "/" + OFF).startsWith(MARK);
                (theirs ? md : off).delete();
            }
            out.add(new Skill(root, d, at, claude));
        }
        return out;
    }

    static Skill find(Context c, String name) {
        for (Skill s : enabled(c)) if (s.name.equals(name)) return s;
        return null;
    }

    /** Switches a skill on or off. False when it couldn't. */
    static synchronized boolean setOn(Skill s, boolean on) { // (never while putMemory writes the file)
        if (!s.hasSwitch()) return false;
        File from = new File(s.dir, on ? OFF : MD), to = new File(s.dir, on ? MD : OFF);
        if (to.isFile() && (on || !from.isFile())) return true; // (so already)
        return from.isFile() && from.renameTo(to);
    }

    /** Moves one of Claude Code's own to the shared skills. Claude Code keeps it: buddy-run links it back there. */
    static synchronized void share(Context c, Skill s) throws Exception { // (never while putMemory writes the file)
        File to = new File(dir(c), s.name);
        // (Buddy's memory skill makes room for the user's own while it is off; if the move fails, putMemory brings it back)
        for (Skill b : all(c)) {
            String[] in = b.memory && !b.on && b.name.equals(s.name) ? to.list() : null;
            if (in != null && in.length == 1) delete(b);
        }
        if (s.name.equals(OWN) || to.exists() || isLink(to))
            throw new IllegalArgumentException(c.getString(R.string.skills_exists, s.name));
        dir(c).mkdirs();
        if (!s.claude || isLink(s.dir) || !s.dir.renameTo(to))
            throw new java.io.IOException(c.getString(R.string.web_unchanged));
    }

    /** "My Skill!" → "my-skill". */
    static String slug(String name) {
        String s = name.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        return s.length() > 64 ? s.substring(0, 64) : s;
    }

    /** A new skill written in Buddy. Returns its name. */
    static String create(Context c, String name, String description, String instructions) throws Exception {
        String n = slug(name);
        if (n.isEmpty()) throw new IllegalArgumentException(c.getString(R.string.skills_need_name));
        File d = new File(dir(c), n);
        if (d.exists() || isLink(d)) throw new IllegalArgumentException(c.getString(R.string.skills_exists, n));
        String desc = description.replace('\n', ' ').trim();
        LinuxPath.write(Linux.root(c), path(c) + "/" + n + "/SKILL.md", "---\nname: " + n + "\ndescription: " + (desc.contains(":") ? "\"" + desc.replace("\"", "'") + "\"" : desc)
                + "\n---\n\n" + instructions.trim() + "\n", 0600);
        return n;
    }

    /**
     * A skill from a file: a .zip or .skill (a folder with a SKILL.md, as Claude exports them) or a SKILL.md itself.
     * Returns its name.
     */
    static String importUri(Context c, Uri uri) throws Exception {
        byte[] data;
        try (InputStream in = c.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IllegalArgumentException(c.getString(R.string.skills_bad_file));
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                o.write(buf, 0, n);
                if (o.size() > 50 << 20) throw new IllegalArgumentException(c.getString(R.string.skills_bad_file));
            }
            data = o.toByteArray();
        }
        boolean zip = data.length > 4 && data[0] == 'P' && data[1] == 'K';
        if (!zip) { // a SKILL.md
            String md = new String(data, StandardCharsets.UTF_8);
            String[] fm = SkillText.frontMatter(md);
            String n = slug(fm[0]);
            if (n.isEmpty() || fm[2].isEmpty()) throw new IllegalArgumentException(c.getString(R.string.skills_bad_file));
            notTaken(c, n);
            LinuxPath.write(Linux.root(c), path(c) + "/" + n + "/SKILL.md", md, 0600);
            return n;
        }
        // the SKILL.md's folder inside the zip (the top one), and its name
        String prefix = null, md = null;
        try (ZipInputStream z = new ZipInputStream(new java.io.ByteArrayInputStream(data))) {
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                String p = e.getName();
                if (e.isDirectory() || !(p.equals("SKILL.md") || p.endsWith("/SKILL.md"))) continue;
                String pre = p.substring(0, p.length() - "SKILL.md".length());
                if (prefix == null || pre.length() < prefix.length()) {
                    prefix = pre;
                    md = new String(readAll(z), StandardCharsets.UTF_8);
                }
            }
        }
        if (md == null) throw new IllegalArgumentException(c.getString(R.string.skills_bad_file));
        String[] fm = SkillText.frontMatter(md);
        String n = slug(!fm[0].isEmpty() ? fm[0] : prefix.replaceAll("/+$", "").replaceAll(".*/", ""));
        if (n.isEmpty()) throw new IllegalArgumentException(c.getString(R.string.skills_bad_file));
        notTaken(c, n);
        String to = path(c) + "/" + n + "/";
        try (ZipInputStream z = new ZipInputStream(new java.io.ByteArrayInputStream(data))) {
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                String p = e.getName();
                if (e.isDirectory() || !p.startsWith(prefix)) continue;
                String in = p.substring(prefix.length());
                if (("/" + in + "/").contains("/../")) continue; // no paths out of the folder
                byte[] b = readAll(z);
                LinuxPath.write(Linux.root(c), to + in, o -> o.write(b), 0600);
            }
        }
        return n;
    }

    /** An import may write over a skill of the user's, not over one of Buddy's or a link. */
    private static void notTaken(Context c, String n) {
        boolean taken = n.equals(OWN) || isLink(new File(dir(c), n));
        for (Skill s : all(c)) taken |= s.name.equals(n) && s.buddys();
        if (taken) throw new IllegalArgumentException(c.getString(R.string.skills_exists, n));
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
        return o.toByteArray();
    }

    static void delete(Skill s) {
        deleteTree(s.dir);
    }

    private static void deleteTree(File f) {
        File[] kids = f.isDirectory() && !isLink(f) ? f.listFiles() : null;
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }

    private static boolean isLink(File f) {
        return java.nio.file.Files.isSymbolicLink(f.toPath());
    }

    /** A file of Buddy's Linux as text, "" when it can't be read. */
    private static String read(File root, String path) {
        try {
            String s = LinuxPath.text(root, LinuxPath.followed(root, path), 1 << 20);
            return s == null ? "" : s;
        } catch (java.io.IOException e) {
            return "";
        }
    }

    static String read(File f) {
        try {
            return new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * A message starting with /name for a skill: what the agent gets. Claude Code has /name itself (null: as typed);
     * the others get the skill's instructions with the message, as they can't always open the file (Codex has no
     * shell with Linux tools off). Buddy's memory skill goes that way to Claude Code too, which has a /memory of its own.
     */
    static String prompt(Context c, String backend, String text) {
        if (!text.startsWith("/")) return null;
        int sp = text.indexOf(' ');
        String name = sp < 0 ? text.substring(1) : text.substring(1, sp);
        boolean claude = "claude".equals(backend);
        if (claude && !name.equals(MEMORY)) return null;
        Skill s = find(c, name);
        if (s == null || claude && !s.memory) return null;
        String rest = sp < 0 ? "" : text.substring(sp + 1).trim();
        String body = SkillText.frontMatter(s.text())[2];
        return "Use the skill \"" + s.name + "\" for this. Its instructions (from " + "/root/.agents/skills/" + s.name
                + "/SKILL.md; other files it mentions are next to it):\n\n" + body + "\n\n---\n\n"
                + (rest.isEmpty() ? "Go ahead." : "User message: " + rest);
    }
}
