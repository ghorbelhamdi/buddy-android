package app.buddy.assistant;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

/**
 * Curated open-standard Agent Skills (SKILL.md) bundled in app assets so the user can add or remove them with one tap
 * inside Settings → Skills without needing an API key or network download.
 */
final class SkillCatalog {
    static final class Entry {
        final String slug;
        final String title;
        final String category;
        final String summary;

        Entry(String slug, String title, String category, String summary) {
            this.slug = slug;
            this.title = title;
            this.category = category;
            this.summary = summary;
        }

        String assetPath() {
            return "skills/" + slug + "/SKILL.md";
        }
    }

    static final List<Entry> ALL = Arrays.asList(
            new Entry("skill-creator", "Skills editor & creator", "Meta",
                    "Design, write, edit, and validate custom SKILL.md folders with clear triggers."),
            new Entry("frontend-design", "Frontend designer", "Design",
                    "Distinctive typography, color contrast, responsive layouts, and accessible UI."),
            new Entry("software-engineering", "Software engineering", "Code",
                    "File-boundary planning, systematic debugging, focused tests, and code review."),
            new Entry("youtube-creator", "YouTube creator", "Creator",
                    "Public transcript research, high-retention hooks, SEO titles, chapters, and thumbnails."),
            new Entry("video-production", "Video production", "Media",
                    "Local FFmpeg trimming, silence removal, captions, loudness, and Remotion exports."),
            new Entry("client-acquisition", "Client acquisition", "Business",
                    "ICP definition, peer-like cold emails, follow-up cadences, and clean proposals."),
            new Entry("humanizer", "Humanizer", "Writing",
                    "Removes robotic AI phrasing, clichés, and filler while keeping exact meaning."),
            new Entry("folder-structure", "Folder structure", "Organization",
                    "Shallow purpose-first directory layouts, _inbox convention, and safe cleanup."),
            new Entry("documents", "Documents (PDF & Office)", "Editing",
                    "Convert, read, and create PDF, DOCX, XLSX, PPTX, and Markdown files locally.")
    );

    private SkillCatalog() {
    }

    /** True when the skill folder exists in Buddy's shared skills (either enabled or switched off). */
    static boolean isAdded(Context c, String slug) {
        File d = new File(Skills.dir(c), slug);
        return new File(d, "SKILL.md").isFile() || new File(d, "SKILL.md.off").isFile();
    }

    /** Copies the bundled SKILL.md into /root/.agents/skills/<slug>/SKILL.md. */
    static void add(Context c, Entry e) throws Exception {
        String md;
        try (InputStream in = c.getAssets().open(e.assetPath())) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
            md = new String(o.toByteArray(), StandardCharsets.UTF_8);
        }
        File d = new File(Skills.dir(c), e.slug);
        d.mkdirs();
        new File(d, "SKILL.md.off").delete();
        Linux.write(new File(d, "SKILL.md"), md);
    }

    /** Removes the skill folder from /root/.agents/skills/<slug>/. */
    static void remove(Context c, String slug) {
        File d = new File(Skills.dir(c), slug);
        if (d.exists()) {
            Skills.delete(new Skills.Skill(d, false));
        }
    }
}
