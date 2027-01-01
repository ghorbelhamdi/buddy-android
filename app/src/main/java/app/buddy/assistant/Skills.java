package app.buddy.assistant;

import android.content.Context;
import android.net.Uri;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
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
        final boolean on;
        /** In Claude Code's own folder: no other agent has it. */
        final boolean claude;

        Skill(File dir, boolean claude) {
            this.dir = dir;
            this.claude = claude;
            name = dir.getName();
            on = new File(dir, MD).isFile();
            description = SkillText.frontMatter(text())[1];
        }

        /** Its SKILL.md, whether it's on or off. */
        String text() {
            File md = new File(dir, MD);
            return read(md.isFile() ? md : new File(dir, OFF));
        }

        /** Buddy's own (see OWN). */
        boolean buddys() {
            return !claude && name.equals(OWN);
        }

        /** Not Buddy's own, which buddy-run names to the agents, nor a link: its files are kept in another place. */
        boolean hasSwitch() {
            return !buddys() && !isLink(dir);
        }
    }

    private static final String MD = "SKILL.md", OFF = "SKILL.md.off";

    private Skills() {
    }

    /** Buddy's own skill, kept up to date with Buddy: not the user's to delete or to write over. */
    static final String OWN = "android-app";

    /**
     * Before Buddy's skill is written: one of the user's that has its name moves to a name of its own (also a changed
     * copy of Buddy's from before 2.9, which was kept elsewhere and had no new-app.sh). False when it couldn't: Buddy's
     * isn't written over it then.
     */
    static boolean makeRoom(Context c) {
        File d = new File(dir(c), OWN), md = new File(d, "SKILL.md");
        if (!md.isFile() || read(md).contains("new-app.sh")) return true; // (none there, or Buddy's)
        String n = OWN + "-mine";
        for (int i = 2; new File(dir(c), n).exists(); i++) n = OWN + "-mine-" + i;
        File to = new File(dir(c), n);
        if (!d.renameTo(to)) return false;
        try {
            Linux.write(new File(to, "SKILL.md"), read(new File(to, "SKILL.md")).replaceFirst("(?m)^name:.*$", "name: " + n));
        } catch (Exception ignored) { // (moved, under its old name inside: nothing is lost)
        }
        return true;
    }

    static File dir(Context c) {
        return new File(Linux.root(c), "root/.agents/skills");
    }

    /** The shared skills, with those switched off: for the pages that manage them. Anything else takes enabled. */
    static List<Skill> all(Context c) {
        return in(dir(c), false);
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
        return isLink(own) ? new ArrayList<>() : in(own, true);
    }

    private static List<Skill> in(File folder, boolean claude) {
        List<Skill> out = new ArrayList<>();
        File[] ds = folder.listFiles();
        if (ds == null) return out;
        java.util.Arrays.sort(ds);
        for (File d : ds) {
            // (Claude Code keeps what it deleted and what it got from the user's account there too)
            if (claude && (isLink(d) || d.getName().startsWith(".") || d.getName().equals("synced"))) continue;
            File md = new File(d, MD), off = new File(d, OFF);
            if (!md.isFile() && !off.isFile()) continue;
            // Both: a backup or an import brought it back, so it's on. (Off is looked at first: were it the other way
            // round, a skill switched off between the two looks would lose its only file.)
            if (off.isFile() && md.isFile() && !isLink(d)) off.delete();
            out.add(new Skill(d, claude));
        }
        return out;
    }

    static Skill find(Context c, String name) {
        for (Skill s : enabled(c)) if (s.name.equals(name)) return s;
        return null;
    }

    /** Switches a skill on or off. False when it couldn't. */
    static boolean setOn(Skill s, boolean on) {
        if (!s.hasSwitch()) return false;
        File from = new File(s.dir, on ? OFF : MD), to = new File(s.dir, on ? MD : OFF);
        if (to.isFile() && (on || !from.isFile())) return true; // (so already)
        return from.isFile() && from.renameTo(to);
    }

    /** Moves one of Claude Code's own to the shared skills. Claude Code keeps it: buddy-run links it back there. */
    static void share(Context c, Skill s) throws Exception {
        File to = new File(dir(c), s.name);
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
        if (d.exists()) throw new IllegalArgumentException(c.getString(R.string.skills_exists, n));
        d.mkdirs();
        String desc = description.replace('\n', ' ').trim();
        Linux.write(new File(d, "SKILL.md"), "---\nname: " + n + "\ndescription: " + (desc.contains(":") ? "\"" + desc.replace("\"", "'") + "\"" : desc)
                + "\n---\n\n" + instructions.trim() + "\n");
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
            if (n.equals(OWN)) throw new IllegalArgumentException(c.getString(R.string.skills_exists, n));
            File d = new File(dir(c), n);
            d.mkdirs();
            Linux.write(new File(d, "SKILL.md"), md);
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
        if (n.equals(OWN)) throw new IllegalArgumentException(c.getString(R.string.skills_exists, n));
        File d = new File(dir(c), n);
        d.mkdirs();
        String root = d.getCanonicalPath() + File.separator;
        try (ZipInputStream z = new ZipInputStream(new java.io.ByteArrayInputStream(data))) {
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                String p = e.getName();
                if (e.isDirectory() || !p.startsWith(prefix)) continue;
                File out = new File(d, p.substring(prefix.length()));
                if (!out.getCanonicalPath().startsWith(root)) continue; // no paths out of the folder
                out.getParentFile().mkdirs();
                try (FileOutputStream f = new FileOutputStream(out)) {
                    f.write(readAll(z));
                }
            }
        }
        return n;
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
     * shell with Linux tools off).
     */
    static String prompt(Context c, String backend, String text) {
        if (!text.startsWith("/") || "claude".equals(backend)) return null;
        int sp = text.indexOf(' ');
        String name = sp < 0 ? text.substring(1) : text.substring(1, sp);
        Skill s = find(c, name);
        if (s == null) return null;
        String rest = sp < 0 ? "" : text.substring(sp + 1).trim();
        String body = SkillText.frontMatter(s.text())[2];
        return "Use the skill \"" + s.name + "\" for this. Its instructions (from " + "/root/.agents/skills/" + s.name
                + "/SKILL.md; other files it mentions are next to it):\n\n" + body + "\n\n---\n\n"
                + (rest.isEmpty() ? "Go ahead." : "User message: " + rest);
    }

    /** The Director's instructions, added to every run of a chat in Video Production mode. */
    static String videoModePrompt(Context c) {
        String body = assetSkill(c, "video-director");
        return body.isEmpty() ? "" : "[VIDEO PRODUCTION]\nFollow this for this and every follow-up in this chat.\n\n" + body;
    }

    /** One module's instructions, which the Director asks for when a video needs that module. */
    static String videoModuleSkill(Context c, String module) {
        String name = "whiteboard".equals(module) ? "whiteboard-explainer"
                : "footage".equals(module) ? "video-editing-studio" : null;
        if (name == null) return "There is no module \"" + module + "\"; use whiteboard or footage.";
        return assetSkill(c, name);
    }

    private static String assetSkill(Context c, String name) {
        try (InputStream in = c.getAssets().open("skills/" + name + "/SKILL.md")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return SkillText.frontMatter(new String(out.toByteArray(), StandardCharsets.UTF_8))[2];
        } catch (Exception e) {
            return "";
        }
    }

    /** The bundled workflow injected by a chat's Video Production Mode, independent of the Skills settings switch. */
    static String videoDirectorModePrompt(Context c) {
        try (InputStream in = c.getAssets().open("skills/video-director/SKILL.md")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            String md = new String(out.toByteArray(), StandardCharsets.UTF_8);
            String body = SkillText.frontMatter(md)[2];
            return "[VIDEO PRODUCTION MODE]\n"
                    + "Follow the Video Production Director workflow for this and every follow-up in this chat. "
                    + "Discuss and ask for the topic, audience/tone, 16:9 or 9:16 format, scene outline, voice persona, module choice (whiteboard explainer drawings or footage editing), and storage location (Internal Movies, SD Card, External storage, or custom folder using the `ask` tool) before rendering. "
                    + "AVAILABLE VOICE PERSONAS FOR NARRATION: andrew (US Male Natural), aria (US Female Smooth), jenny (US Female Energetic), christopher (US Male Deep Narrator), guy (US Male Warm Storyteller), eric (US Male Conversational), michelle (US Female Business), sonia (UK Female British), ryan (UK Male British), davis (US Male Deep Trailer), ana (US Female Playful), or elevenlabs (ElevenLabs Pro). Use the `ask` tool to offer voice persona choices or select the ideal persona for the video's niche. "
                    + "MODULE & LAYOUT TIMELINE: Use Video Production modules (`whiteboard` for drawn explainer scenes and layouts, `footage` for video files). For whiteboard scenes, use high-level layouts (`\"layout\": \"title\"`, `\"steps\"`, `\"compare\"`, `\"checklist\"`, or `\"one_big_idea\"`) with `\"header\"` and `\"items\"` (`icon`, `label`) for collision-free compositions. "
                    + "STRICT SCHEMA & SELF-HEALING LOOP: Follow Section 6 JSON schema rules (`rect`, `circle`, `text`, `w`, `h`, `r`, `fontSize`, `strokeColor`, 6-digit hex colors `#RRGGBB`). Use `clear: true` to clear the board on new topics or pan `(camera.x, camera.y)` to fresh board space. CRITICAL: If `render_whiteboard` returns `status: \"error\"` or `success: false`, YOU MUST NOT CALL `render_whiteboard` WITH IDENTICAL ARGUMENTS AGAIN. You MUST analyze the returned `error` string, modify your storyboard JSON parameters to fix the error, and ONLY THEN re-call `render_whiteboard` with the updated JSON. "
                    + "Use Buddy's browser tools for research; never scan local storage unless explicitly asked. "
                    + "Keep the agent focused on browser_*, ask, whiteboard_preview, whiteboard_find_icon, video_module, video_add_clip, whiteboard_create, whiteboard_add_scenes, render_whiteboard, and share. "
                    + "Use render_whiteboard only after script review. Verify in the tool result that `success: true` and the file is saved successfully before confirming to the user.\n\n"
                    + body;
        } catch (Exception ignored) {
            return "";
        }
    }

    /** The bundled workflow injected by a chat's Whiteboard Mode, independent of the Skills settings switch. */
    static String whiteboardModePrompt(Context c) {
        try (InputStream in = c.getAssets().open("skills/whiteboard-explainer/SKILL.md")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            String md = new String(out.toByteArray(), StandardCharsets.UTF_8);
            String body = SkillText.frontMatter(md)[2];
            return "[WHITEBOARD MODE]\n"
                    + "Follow the Whiteboard Explainer workflow for this and every follow-up in this chat. "
                    + "Discuss and ask for the topic, audience/tone, 16:9 or 9:16 format, scene outline, voice persona, and storage location (Internal Movies, SD Card, External storage, or custom folder using the `ask` tool) before rendering. "
                    + "AVAILABLE VOICE PERSONAS FOR NARRATION: andrew (US Male Natural), aria (US Female Smooth), jenny (US Female Energetic), christopher (US Male Deep Narrator), guy (US Male Warm Storyteller), eric (US Male Conversational), michelle (US Female Business), sonia (UK Female British), ryan (UK Male British), davis (US Male Deep Trailer), ana (US Female Playful), or elevenlabs (ElevenLabs Pro). Use the `ask` tool to offer voice persona choices or select the ideal persona for the video's niche. "
                    + "LAYOUT TEMPLATES (ALWAYS PREFERRED): Use high-level scene layouts (`\"layout\": \"title\"`, `\"steps\"`, `\"compare\"`, `\"checklist\"`, or `\"one_big_idea\"`) with `\"header\"` and `\"items\"` (`icon`, `label`) for perfectly spaced, collision-free compositions. "
                    + "STRICT SCHEMA & SELF-HEALING LOOP: Follow Section 6 JSON schema rules (`rect`, `circle`, `text`, `w`, `h`, `r`, `fontSize`, `strokeColor`, 6-digit hex colors `#RRGGBB`). Use `clear: true` to clear the board on new topics or pan `(camera.x, camera.y)` to fresh board space. CRITICAL: If `render_whiteboard` returns `status: \"error\"` or `success: false`, YOU MUST NOT CALL `render_whiteboard` WITH IDENTICAL ARGUMENTS AGAIN. You MUST analyze the returned `error` string, modify your storyboard JSON parameters to fix the error (e.g. fix element types, hex colors, overlapping text, or scene structure), and ONLY THEN re-call `render_whiteboard` with the updated JSON. "
                    + "Use Buddy's browser tools for research; never scan or use local/internal-storage assets unless the user explicitly asks. "
                    + "Keep the agent focused on browser_*, ask, whiteboard_preview, whiteboard_find_icon, render_whiteboard, and share. "
                    + "Use render_whiteboard only after script review. Verify in the tool result that `success: true` and the file is saved successfully before confirming to the user.\n\n"
                    + body;
        } catch (Exception ignored) {
            return "";
        }
    }

    /** The bundled workflow injected by a chat's Editor Mode (Video Editing Studio), independent of the Skills settings switch. */
    static String editorModePrompt(Context c) {
        try (InputStream in = c.getAssets().open("skills/video-editing-studio/SKILL.md")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            String md = new String(out.toByteArray(), StandardCharsets.UTF_8);
            String body = SkillText.frontMatter(md)[2];
            return "[EDITOR MODE]\n"
                    + "Follow the Video Editing Studio workflow for this and every follow-up in this chat. "
                    + "Discuss and ask for the video format (9:16 Shorts vs 16:9 Long), export quality (1080p vs 720p), voice persona, B-roll, visual effects, and storage location (Internal, SD card, External storage, or custom folder using the `ask` tool) before rendering. "
                    + "AVAILABLE VOICE PERSONAS FOR NARRATION: andrew (US Male Natural), aria (US Female Smooth), jenny (US Female Energetic), christopher (US Male Deep Narrator), guy (US Male Warm Storyteller), eric (US Male Conversational), michelle (US Female Business), sonia (UK Female British), ryan (UK Male British), davis (US Male Deep Trailer), ana (US Female Playful), or elevenlabs (ElevenLabs Pro). "
                    + "LONG-FORM STRATEGY (10+ min videos): For long videos, process and render in chapter parts, then use FFmpeg lossless concat (`-f concat -safe 0 -i inputs.txt -c copy master.mp4`) in shell to combine them. "
                    + "SELF-HEALING ERROR REMEDIATION: If any FFmpeg shell command or tool fails, read the error message, correct the FFmpeg flags/arguments, and automatically re-run the command. "
                    + "Use Buddy's browser tools for research and resource gathering; never scan local storage unless explicitly asked. "
                    + "Keep the agent focused on browser_*, ask, shell, and share. "
                    + "Use hardware-accelerated FFmpeg commands in shell. Verify that the output video file exists and was saved successfully before confirming to the user.\n\n"
                    + body;
        } catch (Exception ignored) {
            return "";
        }
    }
}
