package app.buddy.assistant;

import java.io.File;

/** Run by tools/engine-files-test.sh: copy <from> <to> <sha256> | pick <unpacked> <to> | trim <from> <to>. */
public final class EngineFilesTest {
    public static void main(String[] a) throws Exception {
        try {
            if ("copy".equals(a[0])) System.out.println(EngineFiles.copy(new File(a[1]), new File(a[2]), a[3]));
            else if ("pick".equals(a[0])) EngineFiles.pick(new File(a[1]), new File(a[2]));
            else EngineFiles.trim(new File(a[1]), new File(a[2]));
        } catch (java.io.IOException e) {
            System.out.println(e.getMessage());
        }
    }
}
