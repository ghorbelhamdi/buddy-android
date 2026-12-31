package app.buddy.assistant;

/** Runs SavePlace (tools/save-place-test.sh). */
final class SavePlaceTest {
    static int n, bad;

    static void check(String folder, String name, String want) {
        SavePlace p = SavePlace.of(folder, name, "own.jar");
        String got = p.folder + "|" + p.name;
        n++;
        if (got.equals(want)) return;
        bad++;
        System.out.println("FAILED " + folder + " + " + name + ": " + got + ", not " + want);
    }

    public static void main(String[] a) {
        check("", "", "|own.jar");
        check(null, null, "|own.jar");
        check("", "mod.jar", "|mod.jar");
        check("Sunman", "mod.jar", "Sunman|mod.jar");
        check("Sunman", "", "Sunman|own.jar");
        check("", "Sunman/mod.jar", "Sunman|mod.jar");
        check("Mods/Sunman/", "1.20.1.jar", "Mods/Sunman|1.20.1.jar");
        check("Download/Buddy/Sunman", "mod.jar", "Sunman|mod.jar");
        check("Downloads/Buddy", "mod.jar", "|mod.jar");
        check("/sdcard/Download/Buddy/Sunman", "mod.jar", "Sunman|mod.jar");
        check("", "/storage/emulated/0/Download/Buddy/Sunman/mod.jar", "Sunman|mod.jar");
        check("Buddy/Sunman", "mod.jar", "Sunman|mod.jar");
        check("Sunman/Buddy", "mod.jar", "Sunman/Buddy|mod.jar");
        // never out of Downloads/Buddy
        check("../../DCIM", "x.jpg", "DCIM|x.jpg");
        check("..", "..", "|own.jar");
        check(".. ../.. ../DCIM", ".. ..", "DCIM|own.jar");
        check(" . . /a", ". .x.jpg", "a|x.jpg");
        check("a\\..\\b", "c:d?.txt", "a/b|c_d_.txt");
        check(".hidden", ".nomedia", "hidden|nomedia");
        check("a/b/c/d/e/f/g", "x", "a/b/c/d/e|x");
        check("", "a\nb\u202e.txt", "|a_b_.txt");
        check("", "Übersicht für Müller.pdf", "|Übersicht für Müller.pdf");
        String longName = new String(new char[300]).replace('\0', 'x') + ".jar";
        SavePlace p = SavePlace.of("", longName, "own.jar");
        n++;
        if (p.name.length() != 100 || !p.name.endsWith(".jar")) {
            bad++;
            System.out.println("FAILED a long name: " + p.name.length());
        }
        System.out.println("save place: " + n + " checks, " + bad + " failed");
        if (bad > 0) System.exit(1);
    }
}
