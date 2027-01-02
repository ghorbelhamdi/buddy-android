package android.content;

import java.io.File;

/** Stand-in for tools/skills-test.sh: a home of its own, and files to import from. */
public class Context {
    public final File linux;

    public Context(File linux) {
        this.linux = linux;
    }

    public String getString(int id, Object... args) {
        return "string " + id;
    }

    public ContentResolver getContentResolver() {
        return new ContentResolver();
    }
}
